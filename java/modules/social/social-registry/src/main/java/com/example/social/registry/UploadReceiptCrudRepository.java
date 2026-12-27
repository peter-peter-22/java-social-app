package com.example.social.registry;

import com.example.social.contract.media.UploadReceiptStatus;
import org.jspecify.annotations.NullMarked;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@NullMarked
interface UploadReceiptCrudRepository extends JpaRepository<UploadReceiptEntity, UUID> {

    @Query("SELECT r FROM UploadReceiptEntity r WHERE r.uploadId = :uploadId")
    Optional<UploadReceiptEntity> findByUploadId(UUID uploadId);

    @Query("""
            SELECT count(r) FROM UploadReceiptEntity r
            WHERE r.ownerId = :ownerId AND r.purpose = :purpose AND r.createdAt >= :since
            """)
    long countByOwnerAndPurposeSince(UUID ownerId, com.example.social.contract.media.UploadPurpose purpose,
                                     Instant since);

    @Query("""
            SELECT count(r) FROM UploadReceiptEntity r
            WHERE r.ownerId = :ownerId AND r.createdAt >= :since
            """)
    long countByOwnerSince(UUID ownerId, Instant since);

    @Query("""
            SELECT min(r.createdAt) FROM UploadReceiptEntity r
            WHERE r.ownerId = :ownerId AND r.purpose = :purpose AND r.createdAt >= :since
            """)
    Instant oldestByOwnerAndPurposeSince(UUID ownerId, com.example.social.contract.media.UploadPurpose purpose,
                                         Instant since);

    @Query("""
            SELECT min(r.createdAt) FROM UploadReceiptEntity r
            WHERE r.ownerId = :ownerId AND r.createdAt >= :since
            """)
    Instant oldestByOwnerSince(UUID ownerId, Instant since);

    @Query("""
            SELECT r FROM UploadReceiptEntity r
            WHERE r.status IN :statuses AND r.createdAt < :cutoff
            ORDER BY r.createdAt ASC
            """)
    List<UploadReceiptEntity> findStaleUnconfirmed(List<UploadReceiptStatus> statuses, Instant cutoff,
                                                   org.springframework.data.domain.Pageable pageable);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            UPDATE UploadReceiptEntity r
            SET r.status = :expired
            WHERE r.id = :id AND r.status IN :statuses AND r.createdAt < :cutoff
            """)
    int expireIfStale(UUID id, List<UploadReceiptStatus> statuses, Instant cutoff,
                      UploadReceiptStatus expired);

    @Query("""
            SELECT r FROM UploadReceiptEntity r
            WHERE r.status = :expired AND r.mediaDeletedAt IS NULL
            ORDER BY r.createdAt ASC
            """)
    List<UploadReceiptEntity> findExpiredWithoutMediaDeletion(UploadReceiptStatus expired,
                                                              org.springframework.data.domain.Pageable pageable);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            UPDATE UploadReceiptEntity r
            SET r.mediaDeletedAt = :deletedAt
            WHERE r.id = :id AND r.status = :expired AND r.mediaDeletedAt IS NULL
            """)
    int markMediaDeleted(UUID id, UploadReceiptStatus expired, Instant deletedAt);

    @Query("""
            SELECT r FROM UploadReceiptEntity r
            WHERE r.status = :expired AND r.mediaDeletedAt IS NOT NULL AND r.mediaDeletedAt < :cutoff
            ORDER BY r.createdAt ASC
            """)
    List<UploadReceiptEntity> findPurgeableExpired(UploadReceiptStatus expired, Instant cutoff,
                                                   org.springframework.data.domain.Pageable pageable);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM UploadReceiptEntity r WHERE r.id = :id AND r.status = :expired")
    int deleteExpiredById(UUID id, UploadReceiptStatus expired);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            UPDATE UploadReceiptEntity r
            SET r.status = :confirmed, r.confirmedAt = :confirmedAt
            WHERE r.id = :id AND r.status IN :allowed
            """)
    int confirm(UUID id, List<UploadReceiptStatus> allowed,
                UploadReceiptStatus confirmed, Instant confirmedAt);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            UPDATE UploadReceiptEntity r
            SET r.status = :target
            WHERE r.id = :id AND r.status = :expected
            """)
    int transition(UUID id, UploadReceiptStatus expected, UploadReceiptStatus target);
}
