package com.example.media.api.cleanup;

import org.jspecify.annotations.NullMarked;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/**
 * The policy of the periodic asset cleanup ({@code media.cleanup}).
 *
 * <p>{@link #finalizingMaxDuration()} is the maximum finalization duration: an asset that stays in
 * {@link com.example.media.contract.asset.AssetStatus#FINALIZING} longer than this is a failed
 * upload and is moved to {@code DELETED}. It must be comfortably longer than the slowest legitimate
 * finalize (a video encode plus the completion call) and shorter than the lifetime of a temporary
 * object ({@code minio.uploads-configuration.expiration-days}), because it also decides whether a
 * slow upload can still be finalized after its objects expired.</p>
 *
 * <p>{@link #batchSize()} bounds one page of one step, and {@link #maxBatchesPerRun()} bounds the
 * work of one cycle, so a backlog is drained over several cycles instead of in one long run. The
 * trigger keys of the same block — {@code enabled}, {@code interval}, and {@code initial-delay} —
 * are read by {@link MediaCleanupConfiguration} and {@link AssetCleanupScheduler}, not here.</p>
 */
@ConfigurationProperties(prefix = "media.cleanup")
@NullMarked
public record AssetCleanupProperties(
        @DefaultValue("1h") Duration finalizingMaxDuration,
        @DefaultValue("100") int batchSize,
        @DefaultValue("10") int maxBatchesPerRun
) {
    public AssetCleanupProperties {
        requirePositive(finalizingMaxDuration, "media.cleanup.finalizing-max-duration");
        if (batchSize < 1)
            throw new IllegalArgumentException("media.cleanup.batch-size must be positive: " + batchSize);
        if (maxBatchesPerRun < 1)
            throw new IllegalArgumentException(
                    "media.cleanup.max-batches-per-run must be positive: " + maxBatchesPerRun);
    }

    private static void requirePositive(Duration value, String name) {
        if (value.isNegative() || value.isZero())
            throw new IllegalArgumentException(name + " must be positive: " + value);
    }
}
