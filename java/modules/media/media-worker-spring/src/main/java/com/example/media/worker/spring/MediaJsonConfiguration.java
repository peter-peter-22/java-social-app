package com.example.media.worker.spring;

import com.example.media.json.MediaJson;
import org.jspecify.annotations.NullMarked;
import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * A worker's HTTP JSON speaks the media service's standard shape: the mixins of {@link MediaJson}
 * are applied to the auto-configured Jackson mapper, so the incoming commands deserialize into the
 * same polymorphic transformation specs the registry persists and the completion call serializes
 * the same result shape the API reads.
 */
@Configuration
@NullMarked
public class MediaJsonConfiguration {

    @Bean
    JsonMapperBuilderCustomizer mediaJson() {
        return MediaJson::customize;
    }
}
