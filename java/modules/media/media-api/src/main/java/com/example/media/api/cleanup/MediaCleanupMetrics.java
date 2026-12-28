package com.example.media.api.cleanup;

import io.micrometer.core.instrument.MeterRegistry;
import org.jspecify.annotations.NullMarked;
import org.springframework.stereotype.Component;

/**
 * The counters of the periodic asset cleanup: expired, deleted, and retried assets, one bounded
 * {@code action} tag and one increment per affected asset.
 */
@Component
@NullMarked
public class MediaCleanupMetrics {

    private final MeterRegistry registry;

    public MediaCleanupMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    public void record(AssetCleanup.Result result) {
        increment("expired", result.expired());
        increment("deleted", result.deleted());
        increment("retried", result.retried());
    }

    private void increment(String action, int count) {
        if (count > 0)
            registry.counter("media.cleanup.assets", "action", action).increment(count);
    }
}
