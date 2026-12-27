package com.example.media.registry;

import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * The real registry adapter context of the verification suite: the same entities, repositories,
 * JSON format mapper and Liquibase changelog the media API runs.
 *
 * <p>The verification-only spike entities live in the separate {@code com.example.media.spike}
 * package, so this context's entity scan sees only the production model.
 */
@SpringBootApplication
public class VerificationApplication {
}
