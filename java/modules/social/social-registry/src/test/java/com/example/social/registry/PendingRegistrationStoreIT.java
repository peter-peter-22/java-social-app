package com.example.social.registry;

import com.example.cockroach_db.CockroachIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@Transactional
class PendingRegistrationStoreIT extends CockroachIntegrationTest {
    private static final Instant EXPIRES_AT = Instant.now().plus(24, ChronoUnit.HOURS);

    @Autowired
    private PendingRegistrationStore registrations;
    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void createPersistsOnlyTheTokenHashAndFindsByEmailHandleAndHash() {
        var created = registrations.create(
                "ada@example.com", "password-hash", "Ada Lovelace", "ada", "Pioneer",
                "token-hash", EXPIRES_AT);

        assertThat(created.getId()).isNotNull();
        assertThat(created.getEmail()).isEqualTo("ada@example.com");
        assertThat(created.getPasswordHash()).isEqualTo("password-hash");
        assertThat(created.getUsername()).isEqualTo("Ada Lovelace");
        assertThat(created.getHandle()).isEqualTo("ada");
        assertThat(created.getBio()).isEqualTo("Pioneer");
        assertThat(created.getTokenHash()).isEqualTo("token-hash");
        assertThat(created.getExpiresAt()).isEqualTo(EXPIRES_AT);
        assertThat(created.getCreatedAt()).isNotNull();
        assertThat(created.isExpired(EXPIRES_AT.minusSeconds(1))).isFalse();
        assertThat(created.isExpired(EXPIRES_AT)).isTrue();

        assertThat(registrations.findByEmail("ada@example.com")).contains(created);
        assertThat(registrations.findByHandle("ada")).contains(created);
        assertThat(registrations.findByTokenHash("token-hash")).contains(created);
        assertThat(registrations.findByTokenHash("ev1_raw-token")).isEmpty();

        String storedHash = jdbc.queryForObject(
                "select token_hash from pending_registration where id = ?",
                String.class,
                created.getId());
        assertThat(storedHash).isEqualTo("token-hash");
    }

    @Test
    void locksThePendingRowByTokenHash() {
        var created = registrations.create(
                "grace@example.com", "password-hash", "Grace Hopper", "grace", null,
                "hash-lock", EXPIRES_AT);

        assertThat(registrations.lockByTokenHash("hash-lock")).contains(created);
    }

    @Test
    void unknownTokenHashIsEmpty() {
        assertThat(registrations.findByTokenHash("missing")).isEmpty();
        assertThat(registrations.lockByTokenHash("missing")).isEmpty();
    }

    @Test
    void deletingConsumesThePendingRow() {
        var created = registrations.create(
                "hopper@example.com", "password-hash", "Grace Hopper", "hopper", null,
                "hash-consume", EXPIRES_AT);

        registrations.delete(created);

        assertThat(registrations.findByTokenHash("hash-consume")).isEmpty();
        assertThat(registrations.findByEmail("hopper@example.com")).isEmpty();
        assertThat(registrations.findByHandle("hopper")).isEmpty();
    }

    @Test
    void duplicateEmailIsRejectedByTheUniqueConstraint() {
        registrations.create("email@example.com", "hash", "One", "email_one", null, "hash-1", EXPIRES_AT);

        assertThatThrownBy(() -> registrations.create(
                "email@example.com", "hash", "Two", "email_two", null, "hash-2", EXPIRES_AT))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void duplicateHandleIsRejectedByTheUniqueConstraint() {
        registrations.create("handle-one@example.com", "hash", "One", "shared_handle", null,
                "hash-1", EXPIRES_AT);

        assertThatThrownBy(() -> registrations.create(
                "handle-two@example.com", "hash", "Two", "shared_handle", null, "hash-2", EXPIRES_AT))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void duplicateTokenHashIsRejectedByTheUniqueConstraint() {
        registrations.create("token-one@example.com", "hash", "One", "token_one", null,
                "shared-hash", EXPIRES_AT);

        assertThatThrownBy(() -> registrations.create(
                "token-two@example.com", "hash", "Two", "token_two", null, "shared-hash", EXPIRES_AT))
                .isInstanceOf(DataIntegrityViolationException.class);
    }
}