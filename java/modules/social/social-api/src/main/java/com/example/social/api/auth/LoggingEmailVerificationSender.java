package com.example.social.api.auth;

import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NullMarked;
import org.springframework.stereotype.Component;

/**
 * Development placeholder for {@link EmailVerificationSender}: logs the recipient and raw token
 * instead of sending mail. An SMTP adapter can replace this bean without changing registration.
 */
@Slf4j
@Component
@NullMarked
public class LoggingEmailVerificationSender implements EmailVerificationSender {
    @Override
    public void sendVerification(String email, String rawToken) {
        log.info("verification token for {}: {}", email, rawToken);
    }
}