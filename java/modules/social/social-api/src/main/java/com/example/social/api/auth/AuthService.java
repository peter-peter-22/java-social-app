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
import com.example.social.registry.PendingRegistrationEntity;
import com.example.social.registry.PendingRegistrationStore;
import com.example.social.registry.SocialUserEntity;
import com.example.social.registry.SocialUserStore;
import lombok.RequiredArgsConstructor;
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
 * lookup and before insert. Registration is two-stage: {@link #register} stores a pending
 * registration and hands the raw verification token to {@link EmailVerificationSender}; no account
 * or public profile exists yet. {@link #verifyEmail} locks and consumes the pending registration,
 * then creates the verified user and its public profile in one transaction. Login before
 * verification is therefore unknown/bad credentials (401).</p>
 */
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
    private final PendingRegistrationStore pendingRegistrations;
    private final EmailVerificationSender verificationSender;
    private final PasswordEncoder passwordEncoder;
    private final AccessTokenService accessTokens;
    private final RefreshTokenService refreshTokens;
    private final AuthProperties properties;
    private final Clock clock;

    @Override
    @Transactional(readOnly = true)
    public UserDetails loadUserByUsername(String username) throws UsernameNotFoundException {
        var user = users.findByEmail(normalizeEmail(username))
                .orElseThrow(() -> new UsernameNotFoundException("unknown email"));
        return new SocialUserDetails(user.getId(), user.getEmail(), user.getPasswordHash());
    }

    /**
     * Starts a registration: validates the input, stores a pending registration with the hashed
     * verification token, and sends the raw token through the email boundary. Duplicate email or
     * handle against an existing account/profile or an active pending registration is 400; an
     * expired pending row with the same email or handle is replaced. The transaction also covers
     * the email send, so a sender failure rolls the pending row back.
     */
    @Transactional
    public void register(String email, String password, String username, String handle, @Nullable String bio) {
        var normalized = normalizeEmail(email);
        requireValidEmail(normalized);
        requireStrongPassword(password);
        var normalizedUsername = User.requireValidUsername(username);
        var normalizedHandle = new UserHandle(handle);
        var normalizedBio = User.normalizeBio(bio);
        var now = clock.instant();
        if (users.findByEmail(normalized).isPresent())
            throw new IllegalArgumentException("email is already registered: " + normalized);
        if (profiles.findUserByHandle(normalizedHandle).isPresent())
            throw new IllegalArgumentException("handle is already registered: " + normalizedHandle.value());
        pendingRegistrations.findByEmail(normalized).ifPresent(pending -> {
            if (!pending.isExpired(now))
                throw new IllegalArgumentException("email is already registered: " + normalized);
            pendingRegistrations.delete(pending);
        });
        pendingRegistrations.findByHandle(normalizedHandle.value()).ifPresent(pending -> {
            if (!pending.isExpired(now))
                throw new IllegalArgumentException("handle is already registered: " + normalizedHandle.value());
            pendingRegistrations.delete(pending);
        });
        String raw = "ev1_" + base64Url(randomBytes(VERIFICATION_TOKEN_BYTES));
        pendingRegistrations.create(
                normalized, passwordEncoder.encode(password), normalizedUsername,
                normalizedHandle.value(), normalizedBio, TokenHash.of(raw),
                now.plus(VERIFICATION_TOKEN_TTL));
        verificationSender.sendVerification(normalized, raw);
    }

    /**
     * Consumes a pending registration: creates the verified account and public profile in one
     * transaction. Unknown or expired token is 401; live email/handle conflicts are rechecked and
     * the database uniqueness constraints remain the final concurrency guard.
     */
    @Transactional
    public void verifyEmail(String rawToken) {
        var now = clock.instant();
        PendingRegistrationEntity pending = pendingRegistrations.lockByTokenHash(TokenHash.of(rawToken))
                .orElseThrow(() -> new BadCredentialsException("unknown verification token"));
        if (pending.isExpired(now))
            throw new BadCredentialsException("verification token is not usable");
        if (users.findByEmail(pending.getEmail()).isPresent())
            throw new IllegalArgumentException("email is already registered: " + pending.getEmail());
        if (profiles.findUserByHandle(new UserHandle(pending.getHandle())).isPresent())
            throw new IllegalArgumentException("handle is already registered: " + pending.getHandle());
        SocialUserEntity user = users.createVerified(pending.getEmail(), pending.getPasswordHash(), now);
        profiles.createUser(new User(new UserId(user.getId()), pending.getUsername(),
                new UserHandle(pending.getHandle()), pending.getBio()));
        pendingRegistrations.delete(pending);
    }

    /** Logs in: checks the password, then mints the JWT + refresh pair. */
    @Transactional
    public Login login(String email, String password) {
        SocialUserEntity user = users.findByEmail(normalizeEmail(email))
                .orElseThrow(() -> new BadCredentialsException("bad credentials"));
        if (user.getPasswordHash() == null || !passwordEncoder.matches(password, user.getPasswordHash()))
            throw new BadCredentialsException("bad credentials");
        if (user.getEmailVerifiedAt() == null)
            throw new BadCredentialsException("bad credentials");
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
