package com.example.social.api;

import com.example.social.api.auth.AuthService;
import com.example.social.api.auth.EmailVerificationSender;
import org.jspecify.annotations.Nullable;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;

/**
 * Shared test-only registration helper: drives the real auth use cases while capturing the raw
 * verification token at the outbound email boundary (the only mocked external dependency).
 */
final class TestAuthFixture {
    private TestAuthFixture() {
    }

    /** Registers, captures the emailed token, verifies the email, and returns a login access token. */
    static String registerVerifyAndLogin(
            AuthService authService,
            EmailVerificationSender emailSender,
            String email,
            String password,
            String username,
            String handle,
            @Nullable String bio) {
        authService.register(email, password, username, handle, bio);
        authService.verifyEmail(captureVerificationToken(emailSender, email));
        return authService.login(email, password).accessToken();
    }

    /** Captures the single verification email sent to {@code expectedEmail}. */
    static String captureVerificationToken(EmailVerificationSender emailSender, String expectedEmail) {
        var recipient = ArgumentCaptor.forClass(String.class);
        var token = ArgumentCaptor.forClass(String.class);
        verify(emailSender).sendVerification(recipient.capture(), token.capture());
        assertThat(recipient.getValue()).isEqualTo(expectedEmail);
        return token.getValue();
    }
}