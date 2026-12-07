package com.example.social.registry;

import com.example.cockroach_db.CockroachIntegrationTest;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@Transactional
class AuthRefreshSessionStoreIT extends CockroachIntegrationTest {

    @Autowired
    private SocialUserStore users;
    @Autowired
    private AuthRefreshSessionStore sessions;
    @Autowired
    private EntityManager entityManager;

    @Test
    void createThenFindByHashAndLockByHash() {
        var user = users.create("ada@example.com", "hash");
        var expiresAt = Instant.now().plus(30, ChronoUnit.DAYS);

        var session = sessions.create(user, "hash-1", expiresAt);

        assertThat(session.getId()).isNotNull();
        assertThat(session.getRevokedAt()).isNull();
        assertThat(session.getCreatedAt()).isNotNull();
        assertThat(sessions.findByTokenHash("hash-1")).contains(session);
        assertThat(sessions.lockByTokenHash("hash-1")).contains(session);
    }

    @Test
    void revokeAllForUserRevokesOnlyThatUsersOpenSessions() {
        var ada = users.create("ada@example.com", "hash");
        var grace = users.create("grace@example.com", "hash");
        var expiresAt = Instant.now().plus(30, ChronoUnit.DAYS);
        sessions.create(ada, "ada-open", expiresAt);
        sessions.create(ada, "ada-open-2", expiresAt);
        sessions.create(grace, "grace-open", expiresAt);

        sessions.revokeAllForUser(ada, Instant.now());
        // The bulk update bypasses the persistence context: clear it before reading the rows back.
        entityManager.flush();
        entityManager.clear();

        assertThat(sessions.findByTokenHash("ada-open").orElseThrow().getRevokedAt()).isNotNull();
        assertThat(sessions.findByTokenHash("ada-open-2").orElseThrow().getRevokedAt()).isNotNull();
        assertThat(sessions.findByTokenHash("grace-open").orElseThrow().getRevokedAt()).isNull();
    }

    @Test
    void unknownHashIsEmpty() {
        assertThat(sessions.findByTokenHash("missing")).isEmpty();
        assertThat(sessions.lockByTokenHash("missing")).isEmpty();
    }
}
