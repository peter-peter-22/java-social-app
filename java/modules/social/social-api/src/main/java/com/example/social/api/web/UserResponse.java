package com.example.social.api.web;

import com.example.social.contract.user.User;
import org.jspecify.annotations.Nullable;

/**
 * The reusable public user view. Every endpoint that returns a user uses this shape; credential
 * data is absent by construction.
 */
public record UserResponse(String id, String handle, String username, @Nullable String bio) {

    public static UserResponse of(User user) {
        return new UserResponse(user.id().value().toString(), user.handle().value(), user.username(), user.bio());
    }
}
