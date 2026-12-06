package com.example.social.registry;

import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Optional;

/**
 * The email verification rows behind {@code email_verification_token}: hash-only storage, one
 * lookup by hash. The raw token is returned once at issuance and never persisted.
 */
@Repository
@RequiredArgsConstructor
@NullMarked
public class EmailVerificationStore {
    private final EmailVerificationTokenCrudRepository tokens;

    @Transactional
    public EmailVerificationTokenEntity create(SocialUserEntity user, String tokenHash, Instant expiresAt) {
        return tokens.saveAndFlush(EmailVerificationTokenEntity.builder()
                .user(user)
                .tokenHash(tokenHash)
                .expiresAt(expiresAt)
                .build());
    }

    @Transactional
    public Optional<EmailVerificationTokenEntity> lockByTokenHash(String tokenHash) {
        return tokens.findByTokenHash(tokenHash);
    }
}
