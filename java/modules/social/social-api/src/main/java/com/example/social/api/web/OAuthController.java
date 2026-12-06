package com.example.social.api.web;

import com.example.social.api.auth.AuthService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The Google OAuth stub: both endpoints answer 501 until the provider round-trip is built. The
 * {@code oauth_account} table already exists for the link step (verified email + provider sub).
 */
@RestController
@RequestMapping("/api/oauth/google")
@RequiredArgsConstructor
@NullMarked
@Tag(name = "oauth", description = "Google login (not implemented yet).")
public class OAuthController {
    private final AuthService authService;

    @Operation(summary = "Start Google login",
            responses = @ApiResponse(responseCode = "501", description = "Not implemented yet."))
    @GetMapping("/start")
    ResponseEntity<Void> start() {
        authService.oauthGoogleStart();
        return ResponseEntity.status(HttpStatus.NOT_IMPLEMENTED).build();
    }

    @Operation(summary = "Google login callback",
            responses = @ApiResponse(responseCode = "501", description = "Not implemented yet."))
    @GetMapping("/callback")
    ResponseEntity<Void> callback(@RequestParam("code") String code) {
        authService.oauthGoogleCallback(code);
        return ResponseEntity.status(HttpStatus.NOT_IMPLEMENTED).build();
    }
}
