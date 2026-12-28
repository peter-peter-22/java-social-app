package com.example.media.api.upload;

import com.example.media.contract.asset.AssetDeliveryProtocol;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class MediaUploadMetricsTest {

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final MediaUploadMetrics metrics = new MediaUploadMetrics(registry);

    @Test
    void recordsTheUploadCountersWithBoundedTags() {
        metrics.started("image", true);
        metrics.finalized("image");
        metrics.failed("video", "transform");

        assertThat(registry.get("media.upload.started")
                .tag("media.kind", "image").tag("async", "true").counter().count()).isEqualTo(1.0);
        assertThat(registry.get("media.upload.finalized")
                .tag("media.kind", "image").counter().count()).isEqualTo(1.0);
        assertThat(registry.get("media.upload.failed")
                .tag("media.kind", "video").tag("reason", "transform").counter().count()).isEqualTo(1.0);
        assertThat(registry.getMeters()).hasSize(3);
    }

    @Test
    void mapsDeliveryProtocolsToTheBoundedKinds() {
        assertThat(MediaUploadMetrics.kindOf(AssetDeliveryProtocol.IMAGE)).isEqualTo("image");
        assertThat(MediaUploadMetrics.kindOf(AssetDeliveryProtocol.VIDEO)).isEqualTo("video");
        assertThat(MediaUploadMetrics.kindOf(AssetDeliveryProtocol.HLS_CMAF)).isEqualTo("video");
        assertThat(MediaUploadMetrics.kindOf(AssetDeliveryProtocol.RAW)).isEqualTo("raw");
    }
}
