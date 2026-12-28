package com.example.media.api.cleanup;

import com.example.media.contract.asset.Asset;
import com.example.media.contract.asset.AssetId;
import com.example.media.contract.asset.AssetStatus;
import com.example.media.contract.asset.AssetStatusConflictException;
import com.example.media.contract.port.AssetStore;
import com.example.media.contract.port.ObjectStore;
import com.example.media.registry.database.MediaRegionProperties;
import com.example.observability.MdcContext;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NullMarked;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * The periodic asset cleanup: the two lifecycle steps that keep failed uploads and deleted uploads
 * from leaving rows or objects behind, whatever the deployment runner is.
 *
 * <p><strong>Expire the timed-out finalizing assets.</strong> An asset is registered in
 * {@link AssetStatus#FINALIZING} before its objects are made permanent, and the finalize moves it to
 * {@code READY}. An upload that never gets there — a crashed API, a lost async completion, a worker
 * that never called back — leaves its registrations behind. One that stayed past the maximum
 * finalization duration ({@link AssetCleanupProperties#finalizingMaxDuration()}) is a failed upload:
 * the assets move to {@code DELETED} so the periodic deletion removes them and their objects.</p>
 *
 * <p><strong>Delete the marked assets.</strong> The assets in {@link AssetStatus#DELETED} — marked
 * by this cleanup or by {@link com.example.media.api.upload.DeleteUpload} — are read in batches:
 * their permanent media objects are deleted first, then their registrations. The objects live in
 * the media bucket recorded by the asset's placement; staging objects of failed uploads are never
 * registered and expire by the staging bucket lifecycle. The object calls stay outside every
 * transaction, so the database never waits on object storage.</p>
 *
 * <p>Both steps are idempotent and batched. Two runners may select the same asset; the guarded
 * status updates make that harmless (a transition either wins or changes nothing), and deleting an
 * object or a row that is already gone succeeds. A failed deletion logs the asset, keeps it in
 * {@code DELETED}, and continues with the rest of the batch: the next cycle retries it. A failure
 * never blocks the other assets of a page, and a failing asset never blocks the newer ones, because
 * the page cursor moves past the whole page even when a deletion fails.</p>
 *
 * <p>{@link AssetCleanupScheduler} calls this on a schedule. The use case carries no scheduling of
 * its own, so a different deployment can run the same code from an admin call, a cron job, or a
 * dedicated cleaner deployable without touching this class.</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
@NullMarked
public class AssetCleanup {
    private final AssetStore assetStore;
    private final ObjectStore objectStore;
    private final AssetCleanupProperties properties;
    private final MediaRegionProperties regionProperties;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final MediaCleanupMetrics metrics;
    private final ObservationRegistry observations;

    /** What one cycle did. {@code retried} counts the assets a later cycle tries again. */
    public record Result(int expired, int deleted, int retried) {
    }

    /** Runs one cycle of both steps and reports what it did. */
    public Result cleanup() {
        var region = regionProperties.region();
        var observation = Observation.createNotStarted("media.cleanup.run", observations)
                .lowCardinalityKeyValue("region", region);
        return observation.observe(() -> {
            try (var ignored = MdcContext.with("region", region)) {
                var result = runCycle(region);
                metrics.record(result);
                if (result.expired() == 0 && result.deleted() == 0 && result.retried() == 0)
                    log.debug("Asset cleanup found nothing to do.");
                return result;
            }
        });
    }

    private Result runCycle(String region) {
        var expired = expireTimedOutFinalizing(clock.instant());
        var deletion = deleteMarkedAssets();
        if (expired > 0 || deletion.deleted() > 0 || deletion.retried() > 0)
            log.info("Asset cleanup finished: region={}, expired {}, deleted {}, retried {}.",
                    region, expired, deletion.deleted(), deletion.retried());
        return new Result(expired, deletion.deleted(), deletion.retried());
    }

    /**
     * Step one: moves the assets registered before the cutoff from {@link AssetStatus#FINALIZING} to
     * {@link AssetStatus#DELETED}.
     *
     * <p>The page is ordered by registration, so the first batch holds the stalest assets; a page
     * whose oldest asset is fresh ends the step, because everything after it is fresher.</p>
     */
    private int expireTimedOutFinalizing(Instant now) {
        var cutoff = now.minus(properties.finalizingMaxDuration());
        var expired = 0;
        var cursor = Instant.EPOCH;
        for (int batch = 0; batch < properties.maxBatchesPerRun(); batch++) {
            var page = assetStore.findAssetsInStatus(
                    regionProperties.region(), AssetStatus.FINALIZING, cursor, properties.batchSize());
            if (page.isEmpty())
                break;
            var stale = page.stream()
                    .filter(asset -> asset.createdAt().isBefore(cutoff))
                    .map(Asset::id)
                    .toList();
            if (stale.isEmpty())
                break;
            expired += expire(stale, now);
            cursor = page.getLast().createdAt();
            // A page that is not fully stale has reached the assets registered after the cutoff.
            if (stale.size() < page.size() || page.size() < properties.batchSize())
                break;
        }
        return expired;
    }

    /**
     * One guarded transition in one transaction: the assets become deleted in one guarded transition.
     */
    private int expire(List<AssetId> ids, Instant now) {
        try {
            return transactions.execute(_ -> {
                assetStore.setStatus(regionProperties.region(), ids, AssetStatus.FINALIZING, AssetStatus.DELETED);
                return ids.size();
            });
        } catch (AssetStatusConflictException e) {
            // A completion or another cleanup won the transition of the page: nothing was written,
            // and the next cycle sees the settled statuses. Not an error.
            log.info("Asset cleanup lost the finalizing transition of {} assets: {}",
                    ids.size(), e.getMessage());
            return 0;
        }
    }

    /**
     * Step two: deletes the media objects and then the registrations of the {@link AssetStatus#DELETED}
     * assets, page by page. The asset's placement points at the media bucket; staging objects of a
     * failed upload are never registered and expire by the staging lifecycle.
     */
    private Deletion deleteMarkedAssets() {
        var deleted = 0;
        var retried = 0;
        var cursor = Instant.EPOCH;
        for (int batch = 0; batch < properties.maxBatchesPerRun(); batch++) {
            // The cursor moves past the page even when an asset fails, so one failing asset is
            // retried by the next cycle instead of holding up the assets registered after it.
            var page = assetStore.findAssetsInStatus(
                    regionProperties.region(), AssetStatus.DELETED, cursor, properties.batchSize());
            if (page.isEmpty())
                break;
            for (var asset : page) {
                if (deleteAsset(asset))
                    deleted++;
                else
                    retried++;
            }
            cursor = page.getLast().createdAt();
            if (page.size() < properties.batchSize())
                break;
        }
        return new Deletion(deleted, retried);
    }

    /**
     * Deletes one asset: every registered object, then the registration. The objects go first
     * because the row is the record of what still exists; if an object deletion fails, the row stays
     * deleted and the next cycle retries the whole asset. An object that already expired is not a
     * failure: removing a missing object succeeds.
     */
    private boolean deleteAsset(Asset asset) {
        try (var ignored = MdcContext.with(Map.of(
                "asset.id", asset.id().value().toString(),
                "region", regionProperties.region()))) {
            try {
                for (var object : asset.objects())
                    objectStore.delete(asset.prefix().resolve(object));
            } catch (RuntimeException e) {
                log.warn("Could not delete the objects of asset {}; it stays {} and the next cycle retries.",
                        asset.id().value(), AssetStatus.DELETED, e);
                return false;
            }
            try {
                assetStore.deleteAssets(regionProperties.region(), List.of(asset.id()));
                return true;
            } catch (RuntimeException e) {
                log.warn("Could not delete the registration of asset {}; the next cycle retries.",
                        asset.id().value(), e);
                return false;
            }
        }
    }

    private record Deletion(int deleted, int retried) {
    }
}
