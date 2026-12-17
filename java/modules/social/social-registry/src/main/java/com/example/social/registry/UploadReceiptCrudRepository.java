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

    @Query("SELECT r FROM UploadReceiptEntity r WHERE r.uploadKey = :uploadKey")
    Optional<UploadReceiptEntity> findByUploadKey(String uploadKey);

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
