package com.example.social.api;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * The social API deployable: authentication, public users, and posts. Driven adapters are wired
 * by {@link SocialPersistenceConfiguration}; keeping scanning and JPA enabling there, rather than
 * on this entry point, keeps web-slice tests (which do not auto-configure JPA) from trying to
 * enable the repositories.
 */
@SpringBootApplication
public class Application {
    public static void main(String[] args) {
        SpringApplication.run(Application.class, args);
    }
}
