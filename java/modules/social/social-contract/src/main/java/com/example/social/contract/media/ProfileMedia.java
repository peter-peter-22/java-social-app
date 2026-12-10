package com.example.social.contract.media;

import org.jspecify.annotations.Nullable;

/** The current profile picture and banner of a public user. */
public record ProfileMedia(
        @Nullable MediaAttachment profilePicture,
        @Nullable MediaAttachment profileBanner
) {
}
