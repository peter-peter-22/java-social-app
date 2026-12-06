package com.example.social.registry;

import com.example.social.api.security.TokenHash;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Optional;

/**
 * The refresh session rows behind {@code auth_refresh_session}. Each method is one operation that
 * joins the caller's transaction; rotation locks the presented row for the rest of the caller's
 * transaction, so a concurrent refresh of the same token waits here and then sees the rotated row.
 */
@Repository
@RequiredArgsConstructor
@NullMarked
public class AuthRefreshSessionStore {
    private final AuthRefreshSessionCrudRepository sessions;

    @Transactional
    public AuthRefreshSessionEntity create(SocialUserEntity user, String tokenHash, Instant expiresAt) {
        return sessions.saveAndFlush(AuthRefreshSessionEntity.builder()
                .user(user)
                .tokenHash(tokenHash)
                .expiresAt(expiresAt)
                .build());
    }

    @Transactional(readOnly = true)
    public Optional<AuthRefreshSessionEntity> findByTokenHash(String tokenHash) {
        return sessions.findByTokenHash(tokenHash);
    }

    public Optional<AuthRefreshSessionEntity> lockByTokenHash(String tokenHash) {
        return sessions.findByTokenHashForUpdate(tokenHash);
    }

    public void revokeAllForUser(SocialUserEntity user, Instant now) {
        sessions.revokeAllForUser(user, now);
    }
}
