package com.example.social.api.web;

import com.example.social.api.auth.AuthService;
import com.example.social.api.security.AuthProperties;
import com.example.social.contract.user.User;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The registration and verification endpoints: {@code POST /api/auth/register} (public, 201) and
 * {@code POST /api/auth/verify-email} (public, 204; unknown/expired/consumed token is 401).
 * Registration creates a pending registration and sends the verification email; the account and
 * public profile are created only when the token is verified.
 */
@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
@NullMarked
@Tag(name = "auth", description = "Registration, login, refresh, logout, and the current user.")
public class AuthController {
    private final AuthService authService;
    private final AuthProperties properties;

    @Operation(summary = "Register a user",
            description = "Creates a pending registration and sends the verification email; no account "
                    + "or public profile exists until the email is verified. Duplicate email or handle "
                    + "against an existing account or active pending registration is 400.",
            responses = @ApiResponse(responseCode = "201", description = "Pending registration created; verify the email next."))
    @PostMapping(path = "/register", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Void> register(@Valid @RequestBody RegisterRequest body) {
        authService.register(body.email(), body.password(), body.username(), body.handle(), body.bio());
        return ResponseEntity.status(HttpStatus.CREATED).build();
    }

    @Operation(summary = "Verify an email",
            description = "Consumes the pending registration's verification token and creates the verified "
                    + "account and public profile. Unknown, expired, or consumed is 401.",
            responses = @ApiResponse(responseCode = "204", description = "Email verified; the account is created."))
    @PostMapping(path = "/verify-email", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Void> verifyEmail(@Valid @RequestBody VerifyEmailRequest body) {
        authService.verifyEmail(body.token());
        return ResponseEntity.noContent().build();
    }

    public record RegisterRequest(
            @Email @NotBlank String email,
            @NotBlank String password,
            @NotBlank @Size(max = User.MAX_USERNAME_LENGTH) String username,
            @NotBlank String handle,
            @Size(max = User.MAX_BIO_LENGTH) @Nullable String bio) {
    }

    public record VerifyEmailRequest(@NotBlank String token) {
    }
}
