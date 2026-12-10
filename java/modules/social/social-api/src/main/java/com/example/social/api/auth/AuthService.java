package com.example.social.api.auth;

import com.example.social.api.security.AccessTokenService;
import com.example.social.api.security.AuthProperties;
import com.example.social.api.security.RefreshTokenService;
import com.example.social.api.security.SocialUserDetails;
import com.example.social.api.security.TokenHash;
import com.example.social.contract.port.UserRegistry;
import com.example.social.contract.user.User;
import com.example.social.contract.user.UserHandle;
import com.example.social.contract.user.UserId;
import com.example.social.registry.AuthRefreshSessionStore;
import com.example.social.registry.EmailVerificationStore;
import com.example.social.registry.EmailVerificationTokenEntity;
import com.example.social.registry.SocialUserEntity;
import com.example.social.registry.SocialUserStore;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.Locale;

/**
 * The auth use cases: register, verify email, login, refresh, logout, and the login-time
 * {@link UserDetailsService}.
 *
 * <p>Email normalization is one rule ({@code normalizeEmail}): lowercase + trim before every
 * lookup and before insert. A login with an unverified email is rejected: verification is
 * mandatory, not advisory.</p>
 *
 * <p>Email delivery is deferred: {@link #register} logs the verification token and exposes it
 * through the test-only {@link #lastVerificationTokenForTests} seam. SMTP sends through the same
 * seam later without changing the use case.</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
@NullMarked
public class AuthService implements UserDetailsService {
    private static final Duration VERIFICATION_TOKEN_TTL = Duration.ofHours(24);
    private static final int VERIFICATION_TOKEN_BYTES = 32;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final SocialUserStore users;
    private final UserRegistry profiles;
    private final AuthRefreshSessionStore sessions;
    private final EmailVerificationStore verifications;
    private final PasswordEncoder passwordEncoder;
    private final AccessTokenService accessTokens;
    private final RefreshTokenService refreshTokens;
    private final AuthProperties properties;
    private final Clock clock;

    private static String lastVerificationTokenForTests;

    /** Test-only seam: the raw verification token is otherwise write-only. */
    public static String lastVerificationTokenForTests() {
        return lastVerificationTokenForTests;
    }

    @Override
    @Transactional(readOnly = true)
    public UserDetails loadUserByUsername(String username) throws UsernameNotFoundException {
        var user = users.findByEmail(normalizeEmail(username))
                .orElseThrow(() -> new UsernameNotFoundException("unknown email"));
        return new SocialUserDetails(user.getId(), user.getEmail(), user.getPasswordHash());
    }

    /**
     * Registers a user and mints their verification token; duplicate email or handle is 400. The
     * credential row, public profile, and verification token share one transaction, so a partial
     * account can never be committed.
     */
    @Transactional
    public void register(String email, String password, String username, String handle, @Nullable String bio) {
        var normalized = normalizeEmail(email);
        requireValidEmail(normalized);
        requireStrongPassword(password);
        var normalizedUsername = User.requireValidUsername(username);
        var normalizedHandle = new UserHandle(handle);
        var normalizedBio = User.normalizeBio(bio);
        if (users.findByEmail(normalized).isPresent())
            throw new IllegalArgumentException("email is already registered: " + normalized);
        if (profiles.findUserByHandle(normalizedHandle).isPresent())
            throw new IllegalArgumentException("handle is already registered: " + normalizedHandle.value());
        // TODO investigate if it's safe to persist users before their email is verified
        SocialUserEntity user = users.create(normalized, passwordEncoder.encode(password));
        profiles.createUser(new User(new UserId(user.getId()), normalizedUsername, normalizedHandle, normalizedBio));
        String raw = "ev1_" + base64Url(randomBytes(VERIFICATION_TOKEN_BYTES));
        verifications.create(user, TokenHash.of(raw), clock.instant().plus(VERIFICATION_TOKEN_TTL));
        // TODO leaking the test logic here is questionable. investigate late.
        lastVerificationTokenForTests = raw;
        log.info("verification token for {}: {}", normalized, raw);
    }

    /** Consumes a verification token: marks the user verified. Unknown/expired/used is 401. */
    @Transactional
    public void verifyEmail(String rawToken) {
        var now = clock.instant();
        EmailVerificationTokenEntity token = verifications.lockByTokenHash(TokenHash.of(rawToken))
                .orElseThrow(() -> new BadCredentialsException("unknown verification token"));
        if (token.getConsumedAt() != null || !token.getExpiresAt().isAfter(now))
            throw new BadCredentialsException("verification token is not usable");
        token.markConsumed(now);
        token.getUser().markEmailVerified(now);
    }

    /** Logs in: checks password and verification, then mints the JWT + refresh pair. */
    @Transactional
    public Login login(String email, String password) {
        SocialUserEntity user = users.findByEmail(normalizeEmail(email))
                .orElseThrow(() -> new BadCredentialsException("bad credentials"));
        if (user.getPasswordHash() == null || !passwordEncoder.matches(password, user.getPasswordHash()))
            throw new BadCredentialsException("bad credentials");
        if (user.getEmailVerifiedAt() == null)
            throw new EmailNotVerifiedException();
        AccessTokenService.IssuedAccessToken access = accessTokens.issue(user.getId(), user.getEmail());
        String refresh = refreshTokens.mint(user);
        return new Login(access.token(), access.expiresAt().toString(), refresh);
    }

    /**
     * Rotates the refresh cookie into a new JWT + refresh pair.
     *
     * <p>{@code noRollbackFor}: the reuse/expiry branches revoke the chain <em>and then</em> report
     * the failure by throwing. Without this, the throw would roll the containment revocation back
     * and the stolen chain would stay alive. The only writes on the throw paths are the intended
     * revocations, so committing them is safe.</p>
     */
    @Transactional(noRollbackFor = BadCredentialsException.class)
    public Login refresh(String rawRefreshToken) {
        RefreshTokenService.Rotation rotation = refreshTokens.rotate(rawRefreshToken);
        AccessTokenService.IssuedAccessToken access =
                accessTokens.issue(rotation.user().getId(), rotation.user().getEmail());
        return new Login(access.token(), access.expiresAt().toString(), rotation.rawToken());
    }

    /** Logs out: revokes the presented refresh session; unknown tokens are a no-op. */
    @Transactional
    public void logout(String rawRefreshToken) {
        refreshTokens.revoke(rawRefreshToken);
    }

    /** Google login, step 1 (stub): 501 until the provider round-trip is built. */
    public String oauthGoogleStart() {
        throw new UnsupportedOperationException("google oauth is not implemented yet");
    }

    /** Google login, step 2 (stub): 501 until the provider round-trip is built. */
    public Login oauthGoogleCallback(String code) {
        throw new UnsupportedOperationException("google oauth is not implemented yet");
    }

    /** Normalizes an email to its lookup key: trim + lowercase (one rule, used everywhere). */
    static String normalizeEmail(String email) {
        return email == null ? "" : email.strip().toLowerCase(Locale.ROOT);
    }

    private static void requireValidEmail(String email) {
        if (!email.contains("@") || email.startsWith("@") || email.endsWith("@") || email.contains(" "))
            throw new IllegalArgumentException("email is not valid: " + email);
    }

    private static void requireStrongPassword(String password) {
        if (password == null || password.length() < 12)
            throw new IllegalArgumentException("password must be at least 12 characters");
    }

    private static byte[] randomBytes(int count) {
        var bytes = new byte[count];
        RANDOM.nextBytes(bytes);
        return bytes;
    }

    private static String base64Url(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** A login/refresh answer: the JWT (body) and the refresh token (cookie, by the controller). */
    public record Login(String accessToken, String expiresAt, String refreshToken) {
    }
}
