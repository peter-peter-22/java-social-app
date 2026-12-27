package com.example.social.registry;

import com.example.social.contract.media.UploadReceipt;
import com.example.social.contract.media.UploadReceiptStatus;
import com.example.social.contract.port.UploadReceiptCleanupStore;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** JPA queries and guarded transitions for the social receipt cleanup. */
@Repository
@RequiredArgsConstructor
@NullMarked
public class JpaUploadReceiptCleanupStore implements UploadReceiptCleanupStore {
    private static final List<UploadReceiptStatus> UNCONFIRMED =
            List.of(UploadReceiptStatus.ISSUED, UploadReceiptStatus.READY, UploadReceiptStatus.FAILED);

    private final UploadReceiptCrudRepository receipts;

    @Override
    @Transactional(readOnly = true)
    public List<UploadReceipt> findStaleUnconfirmed(Instant cutoff, int limit) {
        return receipts.findStaleUnconfirmed(UNCONFIRMED, cutoff, PageRequest.of(0, limit)).stream()
                .map(UploadReceiptEntity::toModel)
                .toList();
    }

    @Override
    @Transactional
    public boolean expireIfStale(UUID id, Instant cutoff) {
        return receipts.expireIfStale(id, UNCONFIRMED, cutoff, UploadReceiptStatus.EXPIRED) == 1;
    }

    @Override
    @Transactional(readOnly = true)
    public List<UploadReceipt> findExpiredWithoutMediaDeletion(int limit) {
        return receipts.findExpiredWithoutMediaDeletion(
                        UploadReceiptStatus.EXPIRED, PageRequest.of(0, limit)).stream()
                .map(UploadReceiptEntity::toModel)
                .toList();
    }

    @Override
    @Transactional
    public boolean markMediaDeleted(UUID id, Instant deletedAt) {
        return receipts.markMediaDeleted(id, UploadReceiptStatus.EXPIRED, deletedAt) == 1;
    }

    @Override
    @Transactional(readOnly = true)
    public List<UploadReceipt> findPurgeableExpired(Instant cutoff, int limit) {
        return receipts.findPurgeableExpired(
                        UploadReceiptStatus.EXPIRED, cutoff, PageRequest.of(0, limit)).stream()
                .map(UploadReceiptEntity::toModel)
                .toList();
    }

    @Override
    @Transactional
    public boolean deleteExpired(UUID id) {
        return receipts.deleteExpiredById(id, UploadReceiptStatus.EXPIRED) == 1;
    }
}
