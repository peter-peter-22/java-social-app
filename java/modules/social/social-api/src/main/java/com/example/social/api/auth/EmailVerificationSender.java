package com.example.social.api.auth;

import org.jspecify.annotations.NullMarked;

/**
 * The outbound email boundary: hands the raw verification token to the delivery adapter. The raw
 * token is never persisted; the pending registration stores only its hash.
 */
@NullMarked
public interface EmailVerificationSender {
    /** Sends the verification token to the normalized recipient email. */
    void sendVerification(String email, String rawToken);
}