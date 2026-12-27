package com.example.media.registry.database;

import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/**
 * Wires the region configuration and the pre-Liquibase database bootstrap. The bootstrap is a
 * static bean so it is registered as a BeanPostProcessor before the Liquibase bean is initialized.
 */
@Configuration
@EnableConfigurationProperties(MediaRegionProperties.class)
public class MediaDatabaseConfiguration {

    @Bean
    static BeanPostProcessor mediaDatabaseBootstrap(Environment environment) {
        var properties = Binder.get(environment)
                .bind("media", MediaRegionProperties.class)
                .orElseGet(MediaRegionProperties::defaults);
        return new MediaDatabaseBootstrap(properties);
    }
}
