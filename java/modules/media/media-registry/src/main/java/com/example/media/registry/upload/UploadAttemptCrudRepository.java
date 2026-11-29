package com.example.media.registry.upload;

import com.example.media.contract.asset.AssetStatus;
import com.example.media.contract.upload.UploadAttemptStatus;
import jakarta.persistence.LockModeType;
import org.jspecify.annotations.NullMarked;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@NullMarked
interface UploadAttemptCrudRepository extends JpaRepository<UploadAttemptEntity, UUID> {
    /**
     * The attempt with its references. The original asset is an optional association: the periodic
     * cleanup clears it when it deletes the registration of a failed upload, so this must stay a
     * left join and the attempt must stay readable without it.
     */
    @EntityGraph(attributePaths = {"uploadProcess", "originalAsset"})
    Optional<UploadAttemptEntity> findWithReferencesByAttemptId(UUID attemptId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT a FROM UploadAttemptEntity a WHERE a.attemptId = :attemptId")
    Optional<UploadAttemptEntity> findByAttemptIdForUpdate(UUID attemptId);

    /**
     * Closes the still pending attempts whose original asset the cleanup marked deleted, or whose
     * original asset registration is already gone. One statement: the cleanup runs on a schedule, so
     * it must not read the attempts one by one.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            UPDATE UploadAttemptEntity a
            SET a.status = :failed, a.finishedAt = :now
            WHERE a.status = :pending
              AND (a.originalAsset IS NULL
                   OR a.originalAsset.id IN (SELECT s.id FROM AssetEntity s WHERE s.status = :deleted))
            """)
    int failPendingAttemptsOfDeletedAssets(
            UploadAttemptStatus pending, UploadAttemptStatus failed, AssetStatus deleted, Instant now);
}
