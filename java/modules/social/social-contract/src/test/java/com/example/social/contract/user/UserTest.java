package com.example.social.contract.user;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class UserTest {

    private static final UserId ID = new UserId(UUID.randomUUID());

    @Test
    void normalizesTheDisplayNameBioAndHandle() {
        var user = new User(ID, "  Ada Lovelace  ", new UserHandle("  Ada_01  "), "  Pioneer  ");

        assertThat(user.username()).isEqualTo("Ada Lovelace");
        assertThat(user.handle().value()).isEqualTo("ada_01");
        assertThat(user.bio()).isEqualTo("Pioneer");
    }

    @Test
    void aBlankBioIsAbsent() {
        assertThat(new User(ID, "Ada", new UserHandle("ada"), "   ").bio()).isNull();
        assertThat(new User(ID, "Ada", new UserHandle("ada"), null).bio()).isNull();
    }

    @Test
    void rejectsAnInvalidHandle() {
        assertThatThrownBy(() -> new UserHandle("ab")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new UserHandle("ada-lovelace")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new UserHandle("_ada")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsInvalidPublicText() {
        assertThatThrownBy(() -> new User(ID, " ", new UserHandle("ada"), null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new User(ID, "Ada", new UserHandle("ada"), "x".repeat(User.MAX_BIO_LENGTH + 1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new User(ID, "x".repeat(User.MAX_USERNAME_LENGTH + 1), new UserHandle("ada"), null))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
