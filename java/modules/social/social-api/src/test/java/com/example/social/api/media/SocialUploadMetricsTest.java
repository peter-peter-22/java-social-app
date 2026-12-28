package com.example.social.api.media;

import com.example.social.contract.media.UploadPurpose;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SocialUploadMetricsTest {

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final SocialUploadMetrics metrics = new SocialUploadMetrics(registry);

    @Test
    void recordsTheUploadFlowCountersWithBoundedTags() {
        metrics.permissionIssued(UploadPurpose.POST_IMAGE);
        metrics.permissionRejected(UploadPurpose.POST_IMAGE, "quota");
        metrics.receiptConfirmed(UploadPurpose.POST_IMAGE);
        metrics.cleanup(new UploadReceiptCleanup.Result(4, 2, 1, 3));

        assertThat(registry.get("social.upload.permission.issued")
                .tag("purpose", "post_image").counter().count()).isEqualTo(1.0);
        assertThat(registry.get("social.upload.permission.rejected")
                .tag("purpose", "post_image").tag("reason", "quota").counter().count()).isEqualTo(1.0);
        assertThat(registry.get("social.upload.receipt.confirmed")
                .tag("purpose", "post_image").counter().count()).isEqualTo(1.0);
        assertThat(registry.get("social.upload.cleanup.receipts")
                .tag("action", "expired").counter().count()).isEqualTo(4.0);
        assertThat(registry.get("social.upload.cleanup.receipts")
                .tag("action", "deleted").counter().count()).isEqualTo(2.0);
        assertThat(registry.get("social.upload.cleanup.receipts")
                .tag("action", "retried").counter().count()).isEqualTo(1.0);
        assertThat(registry.get("social.upload.cleanup.receipts")
                .tag("action", "purged").counter().count()).isEqualTo(3.0);
    }
}
