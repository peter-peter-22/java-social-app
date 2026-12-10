package com.example.social.api;

import org.jspecify.annotations.NullMarked;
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
    RestClient.Builder restClientBuilder() {
        return RestClient.builder();
    }
}
