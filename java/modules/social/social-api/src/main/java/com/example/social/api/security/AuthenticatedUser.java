package com.example.social.api.security;

import org.jspecify.annotations.NullMarked;

import java.util.UUID;

/**
 * The request identity carried by a verified access JWT: the {@code sub} claim (user id) and the
 * {@code email} claim. Resolved from the {@code Jwt} by the authentication converter; controllers
 * take this instead of the framework's {@code User}.
 */
@NullMarked
public record AuthenticatedUser(UUID userId, String email) {
}
