package com.example.social.api.web;

import com.example.social.api.auth.AuthService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;

/**
 * The login, refresh, and logout endpoints. The access JWT travels in the JSON body and then in
 * {@code Authorization: Bearer}; the refresh token travels only in the {@code Set-Cookie} /
 * {@code Cookie} headers. Credential answers are {@code Cache-Control: no-store}; never log
 * either token.
 *
 * <p>{@code /refresh} and {@code /logout} are permit-all at the filter level and enforce the
 * cookie themselves (missing/invalid cookie is 401). The cookie is {@code HttpOnly}, {@code
 * Secure}, {@code SameSite=Lax}, scoped to the two endpoints that take it. Login answers the
 * cookie with the refresh TTL; logout clears it.</p>
 */
@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
@NullMarked
public class SessionController {
    /** The refresh cookie: HttpOnly, Secure, Lax, scoped to the two endpoints that take it. */
    static final String REFRESH_COOKIE = "refresh_token";

    private final AuthService authService;

    @Operation(summary = "Log in",
            description = "Checks the password and the email verification, then answers the access JWT "
                    + "in the body and the refresh token in the cookie. Wrong credentials are 401, "
                    + "unverified email is 403.",
            responses = @ApiResponse(responseCode = "200", description = "Logged in."))
    @PostMapping(path = "/login", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<LoginResponse> login(@Valid @RequestBody LoginRequest body) {
        var login = authService.login(body.email(), body.password());
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.SET_COOKIE, refreshCookie(login.refreshToken(), false).toString())
                .body(new LoginResponse(login.accessToken(), login.expiresAt()));
    }

    @Operation(summary = "Rotate the refresh token",
            description = "Consumes the refresh cookie (single-use) and answers a new access JWT plus a "
                    + "new cookie. Reuse of a consumed token revokes the whole chain (401).",
            responses = @ApiResponse(responseCode = "200", description = "Rotated."))
    @PostMapping(path = "/refresh", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<LoginResponse> refresh(
            @CookieValue(name = REFRESH_COOKIE, required = false) String refreshToken) {
        if (refreshToken == null || refreshToken.isBlank())
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        var login = authService.refresh(refreshToken);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.SET_COOKIE, refreshCookie(login.refreshToken(), false).toString())
                .body(new LoginResponse(login.accessToken(), login.expiresAt()));
    }

    @Operation(summary = "Log out",
            description = "Revokes the presented refresh session and clears the cookie.",
            responses = @ApiResponse(responseCode = "204", description = "Logged out."))
    @PostMapping("/logout")
    ResponseEntity<Void> logout(
            @CookieValue(name = REFRESH_COOKIE, required = false) String refreshToken) {
        if (refreshToken != null && !refreshToken.isBlank())
            authService.logout(refreshToken);
        return ResponseEntity.noContent()
                .header(HttpHeaders.SET_COOKIE, refreshCookie("", true).toString())
                .build();
    }

    private static ResponseCookie refreshCookie(String value, boolean cleared) {
        var builder = ResponseCookie.from(REFRESH_COOKIE, value)
                .httpOnly(true)
                .secure(true)
                .sameSite("Lax")
                .path("/api/auth");
        if (cleared)
            return builder.maxAge(Duration.ZERO).build();
        return builder.maxAge(Duration.ofDays(30)).build();
    }

    public record LoginRequest(@Email @NotBlank String email, @NotBlank String password) {
    }

    public record LoginResponse(String accessToken, String expiresAt) {
    }
}

