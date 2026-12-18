package com.example.social.registry;

import jakarta.persistence.LockModeType;
import org.jspecify.annotations.NullMarked;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import java.util.Optional;
import java.util.UUID;

/**
 * The pending registration rows: lookup by normalized email, handle, or token hash. The raw token
 * is never persisted, so consumption looks up by the hash only.
 */
@NullMarked
interface PendingRegistrationCrudRepository extends JpaRepository<PendingRegistrationEntity, UUID> {
    Optional<PendingRegistrationEntity> findByEmail(String email);

    Optional<PendingRegistrationEntity> findByHandle(String handle);

    Optional<PendingRegistrationEntity> findByTokenHash(String tokenHash);

    /** Locks the row so a verification token cannot be consumed twice concurrently. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM PendingRegistrationEntity p WHERE p.tokenHash = :tokenHash")
    Optional<PendingRegistrationEntity> findByTokenHashForUpdate(String tokenHash);
}