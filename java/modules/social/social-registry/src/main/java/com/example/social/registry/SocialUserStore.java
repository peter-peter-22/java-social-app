package com.example.social.registry;

import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** The user rows behind {@code social_user}: create by normalized email, look up by email or id. */
@Repository
@RequiredArgsConstructor
@NullMarked
public class SocialUserStore {
    private final SocialUserCrudRepository users;

    @Transactional
    public SocialUserEntity create(String email, String passwordHash) {
        return users.saveAndFlush(SocialUserEntity.builder()
                .email(email)
                .passwordHash(passwordHash)
                .build());
    }

    /** Creates an already-verified account (the email-verification step creates the row). */
    @Transactional
    public SocialUserEntity createVerified(String email, String passwordHash, Instant verifiedAt) {
        return users.saveAndFlush(SocialUserEntity.builder()
                .email(email)
                .passwordHash(passwordHash)
                .emailVerifiedAt(verifiedAt)
                .build());
    }

    @Transactional(readOnly = true)
    public Optional<SocialUserEntity> findByEmail(String email) {
        return users.findByEmail(email);
    }

    @Transactional(readOnly = true)
    public Optional<SocialUserEntity> findById(UUID id) {
        return users.findById(id);
    }
}
