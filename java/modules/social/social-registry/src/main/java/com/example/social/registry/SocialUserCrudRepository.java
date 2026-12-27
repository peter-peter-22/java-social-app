package com.example.social.registry;

import org.jspecify.annotations.NullMarked;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import jakarta.persistence.LockModeType;

import java.util.Optional;
import java.util.UUID;

/**
 * The user rows: lookup by normalized email and by id. Normalization (lowercase + trim) happens
 * in the service, never here, so every caller shares one rule.
 */
@NullMarked
interface SocialUserCrudRepository extends org.springframework.data.jpa.repository.JpaRepository<SocialUserEntity, UUID> {
    Optional<SocialUserEntity> findByEmail(String email);

    /** Locks the owner row for the upload-quota check/insert transaction. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT u FROM SocialUserEntity u WHERE u.id = :id")
    Optional<SocialUserEntity> lockById(UUID id);
}
