package com.example.social.api.media;

import org.jspecify.annotations.NullMarked;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Enables the social receipt cleanup schedule unless a deployment runs it elsewhere. */
@Configuration
@EnableScheduling
@ConditionalOnProperty(prefix = "social.upload-cleanup", name = "enabled",
        havingValue = "true", matchIfMissing = true)
@NullMarked
public class UploadReceiptCleanupConfiguration {

    @Bean
    UploadReceiptCleanupScheduler uploadReceiptCleanupScheduler(UploadReceiptCleanup cleanup) {
        return new UploadReceiptCleanupScheduler(cleanup);
    }
}
