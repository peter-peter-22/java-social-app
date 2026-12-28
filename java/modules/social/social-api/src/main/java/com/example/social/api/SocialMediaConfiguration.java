package com.example.social.api;

import com.example.media.client.MediaAdminClient;
import io.micrometer.observation.ObservationRegistry;
import org.jspecify.annotations.NullMarked;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

/** Wires the media admin client used for permission issuance and finalized-manifest reads. */
@Configuration
@NullMarked
public class SocialMediaConfiguration {

    @Bean
    MediaAdminClient mediaAdminClient(
            RestClient.Builder builder,
            ObservationRegistry observationRegistry,
            @Value("${social.media.base-url}") String baseUrl,
            @Value("${social.media.admin-key}") String adminKey
    ) {
        return new MediaAdminClient(builder.observationRegistry(observationRegistry), baseUrl, adminKey);
    }
}
