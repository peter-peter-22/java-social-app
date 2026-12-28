package com.example.media.api.upload;

import com.example.media.contract.port.UploadRegistry;
import com.example.media.contract.worker.UploadJobContext;
import com.example.observability.MdcContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NullMarked;
import org.springframework.stereotype.Service;

import java.util.Map;

/**
 * Reports a terminal upload failure to the configured social webhook when no finalized upload
 * exists for the job's upload id. Idempotent: an upload id that already has an upload is left alone,
 * so a losing race or duplicate delivery cannot report failure over the winner.
 */
@Slf4j
@Service
@RequiredArgsConstructor
@NullMarked
public class FailMediaUpload {
    private final UploadRegistry uploadRegistry;
    private final SocialOutcomeWebhook socialOutcomeWebhook;
    private final MediaUploadMetrics metrics;

    public void fail(UploadJobContext context) {
        if (uploadRegistry.findUpload(context.uploadId()).isPresent())
            return;
        var kind = MediaUploadMetrics.kindOf(context.originalFile().deliveryProtocol());
        metrics.failed(kind, "terminal");
        try (var ignored = MdcContext.with(Map.of(
                "upload.id", context.uploadId().value().toString(),
                "media.kind", kind))) {
            log.warn("Upload failed uploadId={} kind={}", context.uploadId().value(), kind);
        }
        if (context.hasOutcomeWebhook())
            socialOutcomeWebhook.failure(context);
    }
}
