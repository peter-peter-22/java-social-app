package com.example.media.api.web;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.jspecify.annotations.Nullable;

/**
 * The admin body that issues one download permission for one file of a finalized upload.
 * {@code uploadKey} names the upload to authorize; {@code transformation} optionally names the
 * variant file to authorize instead of the original (null or blank means the original).
 * {@code expiresInSeconds} optionally overrides the configured default lifetime and is clamped to
 * the configured maximum. Unknown fields are ignored, so the client shape can grow without
 * breaking this DTO.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record AdminDownloadPermissionRequest(
        @Nullable String uploadKey,
        @Nullable String transformation,
        @Nullable Long expiresInSeconds
) {
}