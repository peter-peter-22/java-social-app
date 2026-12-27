package com.example.social.api.auth;

import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NullMarked;
import org.springframework.stereotype.Component;

/**
 * Development placeholder for {@link EmailVerificationSender}: logs the recipient and a
 * non-usable notification, never the raw verification token. An SMTP adapter can replace this bean
 * without changing registration.
 */
@Slf4j
@Component
@NullMarked
public class LoggingEmailVerificationSender implements EmailVerificationSender {
    @Override
    public void sendVerification(String email, String rawToken) {
        log.info("verification email queued for {}", email);
    }
}