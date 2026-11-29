package com.example.media.api.cleanup;

import org.jspecify.annotations.NullMarked;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Schedules the periodic asset cleanup.
 *
 * <p>{@code media.cleanup.enabled} (default {@code true}) is the single switch: a deployment that
 * runs {@link AssetCleanup} from a cron job, a queue consumer, or a dedicated cleaner deployable
 * turns the in-process schedule off here without losing the use case. Scheduling is enabled only
 * with the cleanup, so nothing else in the application starts depending on it implicitly.</p>
 *
 * <p>The policy properties are registered with the other configuration records in
 * {@code MediaApiConfiguration}, so they stay bindable when the schedule is off.</p>
 */
@Configuration
@EnableScheduling
@ConditionalOnProperty(prefix = "media.cleanup", name = "enabled", havingValue = "true", matchIfMissing = true)
@NullMarked
public class MediaCleanupConfiguration {

    @Bean
    AssetCleanupScheduler assetCleanupScheduler(AssetCleanup assetCleanup) {
        return new AssetCleanupScheduler(assetCleanup);
    }
}
