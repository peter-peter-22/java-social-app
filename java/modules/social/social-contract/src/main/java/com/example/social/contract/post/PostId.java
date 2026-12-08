package com.example.social.contract.post;

import java.util.Objects;
import java.util.UUID;

/** The identity of a post. The application reserves the id before the row is written. */
public record PostId(UUID value) {
    public PostId {
        Objects.requireNonNull(value, "value");
    }

    /** Reserves a new post id. */
    public static PostId generate() {
        return new PostId(UUID.randomUUID());
    }
}
