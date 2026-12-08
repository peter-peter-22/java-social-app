package com.example.social.contract.user;

import java.util.Objects;
import java.util.UUID;

/** The identity of a social user: the {@code social_user.id} carried by a post author. */
public record UserId(UUID value) {
    public UserId {
        Objects.requireNonNull(value, "value");
    }
}
