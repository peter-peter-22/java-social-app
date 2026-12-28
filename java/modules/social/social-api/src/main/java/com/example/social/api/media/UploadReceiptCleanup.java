package com.example.social.api.media;

import com.example.media.client.MediaAdminClient;
import com.example.media.contract.upload.UploadId;
import com.example.observability.MdcContext;
import com.example.social.contract.port.UploadReceiptCleanupStore;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NullMarked;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;

/**
 * Expires stale unconfirmed social receipts and deletes their finalized media uploads before
 * purging the social rows. The media delete is intentionally outside the social transaction; a
 * media failure leaves the receipt EXPIRED for the next cycle.
 */
@Slf4j
@Service
@RequiredArgsConstructor
@NullMarked
public class UploadReceiptCleanup {
    private final UploadReceiptCleanupStore receipts;
    private final MediaAdminClient media;
    private final UploadReceiptCleanupProperties properties;
    private final Clock clock;
    private final SocialUploadMetrics metrics;
    private final ObservationRegistry observations;

    public Result cleanup() {
        var observation = Observation.createNotStarted("social.upload.cleanup.run", observations);
        return observation.observe(() -> {
            var now = clock.instant();
            var expired = expireStale(now);
            var deletion = deleteExpiredMedia(now);
            var purged = purgeOldExpired(now);
            var result = new Result(expired, deletion.deleted(), deletion.retried(), purged);
            metrics.cleanup(result);
            if (expired > 0 || deletion.deleted() > 0 || deletion.retried() > 0 || purged > 0)
                log.info("Upload receipt cleanup finished: expired {}, media deleted {}, retried {}, purged {}.",
                        expired, deletion.deleted(), deletion.retried(), purged);
            else
                log.debug("Upload receipt cleanup found nothing to do.");
            return result;
        });
    }

    private int expireStale(Instant now) {
        var cutoff = now.minus(properties.unconfirmedRetention());
        var expired = 0;
        for (int batch = 0; batch < properties.maxBatchesPerRun(); batch++) {
            var page = receipts.findStaleUnconfirmed(cutoff, properties.batchSize());
            if (page.isEmpty())
                break;
            var batchExpired = 0;
            for (var receipt : page) {
                if (receipts.expireIfStale(receipt.id(), cutoff))
                    batchExpired++;
            }
            expired += batchExpired;
            if (page.size() < properties.batchSize() || batchExpired == 0)
                break;
        }
        return expired;
    }

    private Deletion deleteExpiredMedia(Instant now) {
        var deleted = 0;
        var retried = 0;
        for (int batch = 0; batch < properties.maxBatchesPerRun(); batch++) {
            var page = receipts.findExpiredWithoutMediaDeletion(properties.batchSize());
            if (page.isEmpty())
                break;
            var batchDeleted = 0;
            for (var receipt : page) {
                if (deleteMedia(receipt.id(), receipt.uploadId(), now)) {
                    deleted++;
                    batchDeleted++;
                } else {
                    retried++;
                }
            }
            if (page.size() < properties.batchSize() || batchDeleted == 0)
                break;
        }
        return new Deletion(deleted, retried);
    }

    private boolean deleteMedia(java.util.UUID receiptId, java.util.UUID uploadId, Instant now) {
        try (var ignored = MdcContext.with(Map.of(
                "upload.id", uploadId.toString(),
                "receipt.id", receiptId.toString()))) {
            try {
                media.deleteUploadIfPresent(new UploadId(uploadId));
                receipts.markMediaDeleted(receiptId, now);
                return true;
            } catch (RuntimeException e) {
                log.warn("Could not delete media upload {} for expired receipt {}; the next cycle retries.",
                        uploadId, receiptId, e);
                return false;
            }
        }
    }

    private int purgeOldExpired(Instant now) {
        var cutoff = now.minus(properties.expiredRetention());
        var purged = 0;
        for (int batch = 0; batch < properties.maxBatchesPerRun(); batch++) {
            var page = receipts.findPurgeableExpired(cutoff, properties.batchSize());
            if (page.isEmpty())
                break;
            var batchPurged = 0;
            for (var receipt : page) {
                if (receipts.deleteExpired(receipt.id()))
                    batchPurged++;
            }
            purged += batchPurged;
            if (page.size() < properties.batchSize() || batchPurged == 0)
                break;
        }
        return purged;
    }

    public record Result(int expired, int mediaDeleted, int retried, int purged) {
    }

    private record Deletion(int deleted, int retried) {
    }
}
