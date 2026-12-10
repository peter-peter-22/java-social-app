package com.example.social.contract.user;

import org.jspecify.annotations.Nullable;

import java.util.Objects;

/**
 * The public identity of a social user. This is deliberately separate from the credential row:
 * email, password hashes, verification state, and refresh sessions never enter this type.
 */
public record User(
        UserId id,
        String username,
        UserHandle handle,
        @Nullable String bio
) {
    public static final int MAX_USERNAME_LENGTH = 100;
    public static final int MAX_BIO_LENGTH = 500;

    public User {
        Objects.requireNonNull(id, "id");
        username = requireValidUsername(username);
        Objects.requireNonNull(handle, "handle");
        bio = normalizeBio(bio);
    }

    /** The display-name rule shared by registration validation and the domain constructor. */
    public static String requireValidUsername(String username) {
        Objects.requireNonNull(username, "username");
        var normalized = username.strip();
        if (normalized.isEmpty())
            throw new IllegalArgumentException("username must not be blank");
        if (normalized.length() > MAX_USERNAME_LENGTH)
            throw new IllegalArgumentException("username is longer than " + MAX_USERNAME_LENGTH + " characters");
        return normalized;
    }

    /** A blank bio and a missing bio are the same public state: absent. */
    public static @Nullable String normalizeBio(@Nullable String bio) {
        if (bio == null || bio.isBlank())
            return null;
        var normalized = bio.strip();
        if (normalized.length() > MAX_BIO_LENGTH)
            throw new IllegalArgumentException("bio is longer than " + MAX_BIO_LENGTH + " characters");
        return normalized;
    }
}
