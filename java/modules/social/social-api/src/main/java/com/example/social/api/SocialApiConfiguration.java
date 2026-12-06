package com.example.social.api;

import org.jspecify.annotations.NullMarked;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

/**
 * The instant source of the auth services: issuance, expiry, and the tests that assert them share
 * one {@link Clock} instead of reading the wall clock (the media-api pattern).
 */
@Configuration
@NullMarked
public class SocialApiConfiguration {

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
