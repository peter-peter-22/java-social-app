package com.example.social.api.media;

import com.example.social.contract.media.UploadPurpose;
import io.micrometer.core.instrument.MeterRegistry;
import org.jspecify.annotations.NullMarked;
import org.springframework.stereotype.Component;

import java.util.Locale;

/**
 * The upload-flow counters of the social API. The tags are bounded: the upload purpose, a small
 * rejection-reason vocabulary, and the cleanup action. User ids, receipt ids, and upload ids stay in
 * traces and logs.
 */
@Component
@NullMarked
public class SocialUploadMetrics {

    private final MeterRegistry registry;

    public SocialUploadMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    public void permissionIssued(UploadPurpose purpose) {
        registry.counter("social.upload.permission.issued", "purpose", tag(purpose)).increment();
    }

    public void permissionRejected(UploadPurpose purpose, String reason) {
        registry.counter("social.upload.permission.rejected",
                "purpose", tag(purpose), "reason", reason).increment();
    }

    public void receiptConfirmed(UploadPurpose purpose) {
        registry.counter("social.upload.receipt.confirmed", "purpose", tag(purpose)).increment();
    }

    public void cleanup(UploadReceiptCleanup.Result result) {
        increment("expired", result.expired());
        increment("deleted", result.mediaDeleted());
        increment("retried", result.retried());
        increment("purged", result.purged());
    }

    private void increment(String action, int count) {
        if (count > 0)
            registry.counter("social.upload.cleanup.receipts", "action", action).increment(count);
    }

    private static String tag(UploadPurpose purpose) {
        return purpose.name().toLowerCase(Locale.ROOT);
    }
}
