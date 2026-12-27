package com.example.social.contract.port;

import com.example.social.contract.media.UploadReceipt;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * The cleanup-facing view of upload receipts. The unconfirmed statuses are issued, ready, and
 * failed; confirmed receipts are immutable attachment history and are never selected.
 */
public interface UploadReceiptCleanupStore {

    /** Returns stale unconfirmed receipts in creation order, at most {@code limit}. */
    List<UploadReceipt> findStaleUnconfirmed(Instant cutoff, int limit);

    /** Atomically moves one stale receipt to EXPIRED; false when confirmation or another runner won. */
    boolean expireIfStale(UUID id, Instant cutoff);

    /** Returns EXPIRED receipts whose media upload has not yet been deleted. */
    List<UploadReceipt> findExpiredWithoutMediaDeletion(int limit);

    /** Records that the media upload for an EXPIRED receipt was deleted or was already absent. */
    boolean markMediaDeleted(UUID id, Instant deletedAt);

    /** Returns EXPIRED receipts older than the purge cutoff whose media upload was already cleaned. */
    List<UploadReceipt> findPurgeableExpired(Instant cutoff, int limit);

    /** Deletes one already-cleaned EXPIRED receipt. */
    boolean deleteExpired(UUID id);
}
