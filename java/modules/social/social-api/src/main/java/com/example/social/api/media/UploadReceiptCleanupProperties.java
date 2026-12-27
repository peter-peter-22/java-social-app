package com.example.social.api.media;

import org.jspecify.annotations.NullMarked;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/**
 * The periodic unused upload-receipt cleanup ({@code social.upload-cleanup}).
 *
 * <p>An unconfirmed receipt is expired after {@link #unconfirmedRetention()}, then its finalized
 * media upload is deleted through the media admin endpoint. The social row stays in EXPIRED until
 * media deletion succeeds, so a media outage cannot lose the cleanup target. Confirmed receipts
 * are immutable attachment history and are never selected.</p>
 */
@ConfigurationProperties(prefix = "social.upload-cleanup")
@NullMarked
public record UploadReceiptCleanupProperties(
        @DefaultValue("true") boolean enabled,
        @DefaultValue("5m") Duration interval,
        @DefaultValue("1m") Duration initialDelay,
        @DefaultValue("100") int batchSize,
        @DefaultValue("10") int maxBatchesPerRun,
        @DefaultValue("24h") Duration unconfirmedRetention,
        @DefaultValue("30d") Duration expiredRetention
) {
    public UploadReceiptCleanupProperties {
        requirePositive(interval, "social.upload-cleanup.interval");
        if (initialDelay.isNegative())
            throw new IllegalArgumentException("social.upload-cleanup.initial-delay must not be negative");
        if (batchSize < 1)
            throw new IllegalArgumentException("social.upload-cleanup.batch-size must be positive: " + batchSize);
        if (maxBatchesPerRun < 1)
            throw new IllegalArgumentException(
                    "social.upload-cleanup.max-batches-per-run must be positive: " + maxBatchesPerRun);
        requirePositive(unconfirmedRetention, "social.upload-cleanup.unconfirmed-retention");
        requirePositive(expiredRetention, "social.upload-cleanup.expired-retention");
    }

    private static void requirePositive(Duration value, String name) {
        if (value.isNegative() || value.isZero())
            throw new IllegalArgumentException(name + " must be positive: " + value);
    }
}
