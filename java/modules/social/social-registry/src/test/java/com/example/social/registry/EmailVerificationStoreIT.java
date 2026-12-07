package com.example.social.registry;

import com.example.cockroach_db.CockroachIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@Transactional
class EmailVerificationStoreIT extends CockroachIntegrationTest {

    @Autowired
    private SocialUserStore users;
    @Autowired
    private EmailVerificationStore verifications;

    @Test
    void createStoresTheHashAndLocksItByHash() {
        var user = users.create("ada@example.com", "hash");
        var expiresAt = Instant.now().plus(24, ChronoUnit.HOURS);

        var token = verifications.create(user, "hash-ev", expiresAt);

        assertThat(token.getId()).isNotNull();
        assertThat(token.getConsumedAt()).isNull();
        assertThat(token.getCreatedAt()).isNotNull();
        assertThat(verifications.lockByTokenHash("hash-ev")).contains(token);
    }

    @Test
    void unknownHashIsEmpty() {
        assertThat(verifications.lockByTokenHash("missing")).isEmpty();
    }
}
