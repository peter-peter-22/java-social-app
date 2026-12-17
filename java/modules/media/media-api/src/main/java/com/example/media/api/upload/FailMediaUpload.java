package com.example.media.api.upload;

import com.example.media.contract.port.UploadRegistry;
import com.example.media.contract.worker.UploadJobContext;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * Reports a terminal upload failure to the configured social webhook when no finalized upload
 * exists for the job's upload key. Idempotent: a key that already has an upload is left alone, so a
 * losing race or duplicate delivery cannot report failure over the winner.
 */
@Service
@RequiredArgsConstructor
public class FailMediaUpload {
    private final UploadRegistry uploadRegistry;
    private final SocialOutcomeWebhook socialOutcomeWebhook;

    public void fail(UploadJobContext context) {
        if (uploadRegistry.findUpload(context.uploadKey()).isPresent())
            return;
        if (context.hasOutcomeWebhook())
            socialOutcomeWebhook.failure(context);
    }
}
