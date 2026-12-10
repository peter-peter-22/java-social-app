package com.example.social.api.web;

import com.example.social.api.user.UserDetails;
import com.example.social.contract.user.User;
import org.jspecify.annotations.Nullable;

/**
 * The reusable public user view. Every endpoint that returns a user uses this shape; credential
 * data is absent by construction. Profile media uses the same attachment DTO as posts.
 */
public record UserResponse(
        String id,
        String handle,
        String username,
        @Nullable String bio,
        @Nullable MediaAttachmentResponse profilePicture,
        @Nullable MediaAttachmentResponse profileBanner
) {

    public static UserResponse of(User user) {
        return of(new UserDetails(user, new com.example.social.contract.media.ProfileMedia(null, null)));
    }

    public static UserResponse of(UserDetails details) {
        var user = details.user();
        return new UserResponse(
                user.id().value().toString(),
                user.handle().value(),
                user.username(),
                user.bio(),
                details.media().profilePicture() == null
                        ? null
                        : MediaAttachmentResponse.of(details.media().profilePicture()),
                details.media().profileBanner() == null
                        ? null
                        : MediaAttachmentResponse.of(details.media().profileBanner()));
    }
}
