package com.example.social.registry;

import com.example.cockroach_db.CockroachIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@Transactional
class SocialUserStoreIT extends CockroachIntegrationTest {

    @Autowired
    private SocialUserStore users;

    @Test
    void createPersistsAndFindsByEmailAndId() {
        var created = users.create("ada@example.com", "hash");

        assertThat(created.getId()).isNotNull();
        assertThat(created.getEmail()).isEqualTo("ada@example.com");
        assertThat(created.getPasswordHash()).isEqualTo("hash");
        assertThat(created.getEmailVerifiedAt()).isNull();
        assertThat(created.getCreatedAt()).isNotNull();

        assertThat(users.findByEmail("ada@example.com")).contains(created);
        assertThat(users.findById(created.getId())).contains(created);
    }

    @Test
    void duplicateEmailIsRejectedByTheUniqueConstraint() {
        users.create("grace@example.com", "hash");

        assertThatThrownBy(() -> users.create("grace@example.com", "other"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }
}
