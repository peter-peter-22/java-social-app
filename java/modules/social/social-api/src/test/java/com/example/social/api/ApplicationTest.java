package com.example.social.api;

import com.example.cockroach_db.CockroachIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * The context smoke test: the fully wired social API context loads against a testcontainer
 * database with an ephemeral RSA key (no secret files in the repo).
 */
@SpringBootTest
class ApplicationTest extends CockroachIntegrationTest {

    @DynamicPropertySource
    static void registerTestKey(DynamicPropertyRegistry registry) {
        TestJwtKeys.register(registry);
    }

    @Test
    void contextLoads() {
    }
}

