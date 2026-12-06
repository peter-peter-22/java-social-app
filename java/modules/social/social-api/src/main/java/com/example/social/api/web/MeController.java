package com.example.social.api.web;

import com.example.social.api.security.AuthenticatedUser;
import com.example.social.api.security.SecurityConfiguration;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The current-user endpoint: the identity of the presented access JWT. The only protected resource
 * of the minimal plan; it proves the Bearer path works end to end.
 */
@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
@NullMarked
public class MeController {

    @Operation(summary = "The current user",
            description = "The identity of the presented access JWT.",
            security = @SecurityRequirement(name = "bearerJwt"),
            responses = @ApiResponse(responseCode = "200", description = "The current user."))
    @GetMapping(path = "/me", produces = MediaType.APPLICATION_JSON_VALUE)
    MeResponse me(JwtAuthenticationToken authentication) {
        AuthenticatedUser user = SecurityConfiguration.authenticatedUser(authentication.getToken());
        return new MeResponse(user.userId().toString(), user.email());
    }

    public record MeResponse(String id, String email) {
    }
}
