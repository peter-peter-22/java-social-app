package com.example.social.api.web;

import com.example.social.api.openapi.OpenApiConfig;
import com.example.social.api.user.ReadUser;
import com.example.social.contract.user.UserHandle;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The public user endpoint: {@code GET /api/users/{handle}}. A malformed handle is 400 and an
 * unknown handle is 404. The response is safe to expose; credentials are never part of it.
 */
@RestController
@RequestMapping("/api/users")
@RequiredArgsConstructor
@NullMarked
@Tag(name = "users", description = "Read public user profiles.")
public class UserController {
    private final ReadUser readUser;

    @Operation(summary = "Read a user",
            description = "Reads a public profile by its handle. The lookup is case-insensitive.",
            security = @SecurityRequirement(name = OpenApiConfig.BEARER_JWT_SCHEME),
            responses = {
                    @ApiResponse(responseCode = "200", description = "The public user profile."),
                    @ApiResponse(responseCode = "404", description = "The user does not exist.",
                            content = @Content)})
    @GetMapping(path = "/{handle}", produces = MediaType.APPLICATION_JSON_VALUE)
    UserResponse readUser(@PathVariable String handle) {
        return UserResponse.of(readUser.read(new UserHandle(handle)));
    }
}
