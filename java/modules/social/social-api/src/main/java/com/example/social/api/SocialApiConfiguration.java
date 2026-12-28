package com.example.social.api;

import com.example.social.api.media.MediaWebhookProperties;
import com.example.social.api.media.UploadQuotaProperties;
import com.example.social.api.media.UploadReceiptCleanupProperties;
import io.micrometer.observation.ObservationRegistry;
import org.jspecify.annotations.NullMarked;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClient;

import java.time.Clock;

/**
 * The instant source of the auth services: issuance, expiry, and the tests that assert them share
 * one {@link Clock} instead of reading the wall clock (the media-api pattern). The transaction
 * template lets application services keep remote media checks outside their database transaction.
 */
@Configuration
@EnableConfigurationProperties({MediaWebhookProperties.class, UploadQuotaProperties.class,
        UploadReceiptCleanupProperties.class})
@NullMarked
public class SocialApiConfiguration {

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    TransactionTemplate transactionTemplate(PlatformTransactionManager transactionManager) {
        return new TransactionTemplate(transactionManager);
    }

    /** One outbound HTTP builder shared by server-to-server clients (root project convention). */
    @Bean
    RestClient.Builder restClientBuilder(ObservationRegistry observationRegistry) {
        // The observation registry turns every client call into a Micrometer observation (span and
        // metrics) that propagates the trace context to the media service.
        return RestClient.builder().observationRegistry(observationRegistry);
    }
}
