package com.example.social.api.security;

import com.example.social.registry.AuthRefreshSessionEntity;
import com.example.social.registry.SocialUserEntity;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.Clock;
import java.util.Base64;

/**
 * The opaque refresh use case: mints single-use random tokens, rotates them, and detects reuse.
 *
 * <p>The token is {@code rt1_} + 32 random bytes (base64url, 256 bits): unguessable by entropy, so
 * no HMAC secret is needed. Only the SHA-256 hash is stored; the raw token travels once in the
 * login/refresh answer and then only inside the HttpOnly cookie.</p>
 *
 * <p>Rotation (one transaction): the presented row is locked, revoked, and linked to its
 * replacement. Presenting an already-rotated token means the cookie was copied: the whole chain
 * for that user is revoked and the caller must log in again.</p>
 *
 * <p>No {@code @Transactional} here: the caller ({@code AuthService}) owns the transaction, so a
 * reuse throw does not mark an inner transaction rollback-only and silently undo the containment
 * revocation (see {@code AuthService#refresh}).</p>
 */
@Service
@RequiredArgsConstructor
@NullMarked
public class RefreshTokenService {
    /** Tells a refresh token apart from every other bearer credential of the service. */
    static final String TOKEN_PREFIX = "rt1_";
    /** The full 256 bits of the token's entropy. */
    private static final int TOKEN_BYTES = 32;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final com.example.social.registry.AuthRefreshSessionStore sessions;
    private final AuthProperties properties;
    private final Clock clock;

    /** Mints the first session of a login: one row, one raw token, returned once. */
    public String mint(SocialUserEntity user) {
        var raw = generateToken();
        sessions.create(user, TokenHash.of(raw), clock.instant().plus(properties.refreshTokenTtl()));
        return raw;
    }

    /**
     * Rotates the presented token: revokes it, mints its replacement, and returns the raw
     * replacement. A rotated/consumed token triggers chain revocation (theft containment).
     */
    public Rotation rotate(String presentedRawToken) {
        var now = clock.instant();
        var session = sessions.lockByTokenHash(TokenHash.of(presentedRawToken))
                .orElseThrow(() -> new BadCredentialsException("unknown refresh token"));
        if (session.getRevokedAt() != null) {
            sessions.revokeAllForUser(session.getUser(), now);
            throw new BadCredentialsException("refresh token reuse detected");
        }
        if (!session.getExpiresAt().isAfter(now)) {
            sessions.revokeAllForUser(session.getUser(), now);
            throw new BadCredentialsException("refresh token expired");
        }
        var replacementRaw = generateToken();
        var replacement = sessions.create(
                session.getUser(), TokenHash.of(replacementRaw), now.plus(properties.refreshTokenTtl()));
        session.markRotated(replacement, now);
        return new Rotation(session.getUser(), replacementRaw);
    }

    /** Revokes one session (logout): the cookie value dies, the rest of the user's devices live. */
    public void revoke(String presentedRawToken) {
        sessions.lockByTokenHash(TokenHash.of(presentedRawToken))
                .ifPresent(session -> session.revoke(clock.instant()));
    }

    private static String generateToken() {
        return TOKEN_PREFIX + base64Url(randomBytes(TOKEN_BYTES));
    }

    private static byte[] randomBytes(int count) {
        var bytes = new byte[count];
        RANDOM.nextBytes(bytes);
        return bytes;
    }

    private static String base64Url(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** A successful rotation: whose session it is, and the raw replacement (returned once). */
    public record Rotation(SocialUserEntity user, String rawToken) {
    }
}
