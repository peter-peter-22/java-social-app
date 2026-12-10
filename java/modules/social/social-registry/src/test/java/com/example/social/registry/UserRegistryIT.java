package com.example.social.registry;

import com.example.cockroach_db.CockroachIntegrationTest;
import com.example.social.contract.port.UserRegistry;
import com.example.social.contract.user.User;
import com.example.social.contract.user.UserHandle;
import com.example.social.contract.user.UserId;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@Transactional
class UserRegistryIT extends CockroachIntegrationTest {

    @Autowired
    private UserRegistry users;
    @Autowired
    private SocialUserStore accounts;

    @Test
    void createPersistsAndFindsByNormalizedHandleAndId() {
        var account = accounts.create("ada@example.com", "hash");
        var user = new User(new UserId(account.getId()), "Ada Lovelace", new UserHandle("Ada_01"), "Pioneer");

        var stored = users.createUser(user);

        assertThat(stored).isEqualTo(user);
        assertThat(users.findUserById(user.id())).contains(user);
        assertThat(users.findUserByHandle(new UserHandle("ADA_01"))).contains(user);
        assertThat(users.findUserByHandle(new UserHandle("missing"))).isEmpty();
        assertThat(users.findUserById(new UserId(UUID.randomUUID()))).isEmpty();
    }

    @Test
    void duplicateHandleIsRejectedByTheUniqueConstraint() {
        var ada = accounts.create("ada@example.com", "hash");
        users.createUser(new User(new UserId(ada.getId()), "Ada", new UserHandle("ada"), null));
        var grace = accounts.create("grace@example.com", "hash");

        assertThatThrownBy(() -> users.createUser(
                new User(new UserId(grace.getId()), "Grace", new UserHandle("ada"), null)))
                .isInstanceOf(DataIntegrityViolationException.class);
    }
}
