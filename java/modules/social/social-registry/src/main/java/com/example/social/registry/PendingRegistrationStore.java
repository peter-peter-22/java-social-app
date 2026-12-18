package com.example.social.registry;

import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Optional;

/**
 * The pending registration rows behind {@code pending_registration}: a registration that has not
 * been verified yet. Only the verification token hash is stored; the raw token is handed to the
 * email sender once and never persisted.
 */
@Repository
@RequiredArgsConstructor
@NullMarked
public class PendingRegistrationStore {
    private final PendingRegistrationCrudRepository registrations;

    @Transactional
    public PendingRegistrationEntity create(
            String email,
            String passwordHash,
            String username,
            String handle,
            @Nullable String bio,
            String tokenHash,
            Instant expiresAt) {
        return registrations.saveAndFlush(PendingRegistrationEntity.builder()
                .email(email)
                .passwordHash(passwordHash)
                .username(username)
                .handle(handle)
                .bio(bio)
                .tokenHash(tokenHash)
                .expiresAt(expiresAt)
                .build());
    }

    @Transactional(readOnly = true)
    public Optional<PendingRegistrationEntity> findByEmail(String email) {
        return registrations.findByEmail(email);
    }

    @Transactional(readOnly = true)
    public Optional<PendingRegistrationEntity> findByHandle(String handle) {
        return registrations.findByHandle(handle);
    }

    @Transactional(readOnly = true)
    public Optional<PendingRegistrationEntity> findByTokenHash(String tokenHash) {
        return registrations.findByTokenHash(tokenHash);
    }

    /**
     * Locks the pending row for the caller's transaction, so two concurrent verification attempts
     * cannot consume the same token. The caller owns the transaction.
     */
    public Optional<PendingRegistrationEntity> lockByTokenHash(String tokenHash) {
        return registrations.findByTokenHashForUpdate(tokenHash);
    }

    /** Consumes the pending registration; the caller's transaction commits the account creation. */
    @Transactional
    public void delete(PendingRegistrationEntity registration) {
        registrations.delete(registration);
        registrations.flush();
    }
}