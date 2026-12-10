package com.example.social.api.web;

import com.example.social.api.openapi.OpenApiConfig;
import com.example.social.api.security.SecurityConfiguration;
import com.example.social.api.user.ReadUser;
import com.example.social.api.user.UpdateProfile;
import com.example.social.contract.user.UserHandle;
import com.example.social.contract.user.UserId;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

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
    private final UpdateProfile updateProfile;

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

    @Operation(summary = "Update the caller's public profile",
            description = "Updates the display name and profile media atomically. Each media field "
                    + "supports KEEP, SET with an upload receipt id, or CLEAR.",
            security = @SecurityRequirement(name = OpenApiConfig.BEARER_JWT_SCHEME),
            responses = {
                    @ApiResponse(responseCode = "200", description = "The updated public profile."),
                    @ApiResponse(responseCode = "404", description = "The user or upload receipt does not exist.",
                            content = @Content)})
    @PatchMapping(path = "/me/profile",
            consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    UserResponse updateProfile(JwtAuthenticationToken authentication,
                               @Valid @RequestBody UpdateProfileRequest body) {
        var caller = SecurityConfiguration.authenticatedUser(authentication.getToken());
        var updated = updateProfile.update(
                new UserId(caller.userId()),
                new UpdateProfile.Request(
                        body.username(),
                        changeOf(body.profilePicture()),
                        changeOf(body.profileBanner())));
        return UserResponse.of(updated);
    }

    private static UpdateProfile.@Nullable MediaChange changeOf(@Nullable ProfileMediaRequest request) {
        return request == null ? null : new UpdateProfile.MediaChange(request.action(), request.receiptId());
    }

    public record UpdateProfileRequest(
            @Nullable @Size(max = com.example.social.contract.user.User.MAX_USERNAME_LENGTH) String username,
            @Nullable @Valid ProfileMediaRequest profilePicture,
            @Nullable @Valid ProfileMediaRequest profileBanner
    ) {
    }

    public record ProfileMediaRequest(
            @NotNull UpdateProfile.Action action,
            @Nullable UUID receiptId
    ) {
    }
}
