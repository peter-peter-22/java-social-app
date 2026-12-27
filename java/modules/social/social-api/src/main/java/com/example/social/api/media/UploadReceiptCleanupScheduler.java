package com.example.social.api.media;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NullMarked;
import org.springframework.scheduling.annotation.Scheduled;

/** The trigger of the periodic social receipt cleanup; a failed cycle is retried next time. */
@Slf4j
@RequiredArgsConstructor
@NullMarked
public class UploadReceiptCleanupScheduler {
    private final UploadReceiptCleanup cleanup;

    @Scheduled(
            fixedDelayString = "${social.upload-cleanup.interval:5m}",
            initialDelayString = "${social.upload-cleanup.initial-delay:1m}")
    void cleanup() {
        try {
            cleanup.cleanup();
        } catch (RuntimeException e) {
            log.error("The periodic upload-receipt cleanup cycle failed; the next cycle retries.", e);
        }
    }
}
