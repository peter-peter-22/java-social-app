package com.example.social.registry;

import org.jspecify.annotations.NullMarked;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * The refresh session rows. Rotation and theft detection lock one row at a time
 * ({@code findByTokenHashForUpdate}); chain revocation is a plain bulk update.
 */
@NullMarked
interface AuthRefreshSessionCrudRepository extends JpaRepository<AuthRefreshSessionEntity, UUID> {

    Optional<AuthRefreshSessionEntity> findByTokenHash(String tokenHash);

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query(
            "SELECT s FROM AuthRefreshSessionEntity s WHERE s.tokenHash = :tokenHash")
    Optional<AuthRefreshSessionEntity> findByTokenHashForUpdate(String tokenHash);

    @org.springframework.data.jpa.repository.Modifying
    @org.springframework.data.jpa.repository.Query(
            "UPDATE AuthRefreshSessionEntity s SET s.revokedAt = :now "
                    + "WHERE s.user = :user AND s.revokedAt IS NULL")
    int revokeAllForUser(SocialUserEntity user, java.time.Instant now);
}
