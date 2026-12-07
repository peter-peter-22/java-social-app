package com.example.social.api;

import org.jspecify.annotations.NullMarked;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

/**
 * The composition root for the social API's driven adapters. The {@code social-registry} module's
 * entities and repositories are enabled here, and its adapter beans are scanned in. This lives in
 * a plain {@link Configuration}, not on {@link Application}, so that web-slice tests (which do not
 * auto-configure JPA) do not try to enable the repositories or need a database.
 */
@Configuration
@NullMarked
@ComponentScan(basePackages = {"com.example.social.registry"})
@EntityScan("com.example.social.registry")
@EnableJpaRepositories("com.example.social.registry")
public class SocialPersistenceConfiguration {
}
