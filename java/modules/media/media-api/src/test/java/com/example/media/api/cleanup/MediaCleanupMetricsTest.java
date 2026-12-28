package com.example.media.api.cleanup;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class MediaCleanupMetricsTest {

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final MediaCleanupMetrics metrics = new MediaCleanupMetrics(registry);

    @Test
    void recordsEachActionOfTheCycleAndSkipsZeroCounts() {
        metrics.record(new AssetCleanup.Result(2, 3, 0));

        assertThat(registry.get("media.cleanup.assets")
                .tag("action", "expired").counter().count()).isEqualTo(2.0);
        assertThat(registry.get("media.cleanup.assets")
                .tag("action", "deleted").counter().count()).isEqualTo(3.0);
        assertThat(registry.find("media.cleanup.assets").tag("action", "retried").counter()).isNull();
    }
}
