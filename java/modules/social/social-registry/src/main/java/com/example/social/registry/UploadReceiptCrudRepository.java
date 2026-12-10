package com.example.social.registry;

import com.example.social.contract.media.UploadReceiptStatus;
import org.jspecify.annotations.NullMarked;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.UUID;

@NullMarked
interface UploadReceiptCrudRepository extends JpaRepository<UploadReceiptEntity, UUID> {

    /**
     * Confirms exactly one ISSUED receipt. A concurrent confirmation or an already confirmed
     * receipt updates nothing, which lets the adapter report the single-use violation without a
     * lost update.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            UPDATE UploadReceiptEntity r
            SET r.status = :confirmed, r.confirmedAt = :confirmedAt
            WHERE r.id = :id AND r.status = :issued
            """)
    int confirm(UUID id, UploadReceiptStatus issued, UploadReceiptStatus confirmed, Instant confirmedAt);
}
