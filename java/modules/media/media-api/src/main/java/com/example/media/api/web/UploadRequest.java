package com.example.media.api.web;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.jspecify.annotations.Nullable;

import java.util.List;

/**
 * The JSON body part of an upload request. Unknown fields are ignored, so the client shape
 * can grow without breaking this DTO. {@code async} requests queued eager and incoming
 * transformations. Raw uploads reject transformations and {@code async=true}.
 *
 * <p>{@code permission} is the raw upload token issued by the admin endpoint. When it is present,
 * the constraints stored with it are authoritative: the upload must match them, and it takes its
 * upload id and visibility from them. A request without a permission is public, it generates a
 * fresh upload id at upload start, and it is accepted only while the deployment does not require
 * a permission. The upload id is never supplied by the client. Image and video uploads require
 * {@code incomingTransformation}: the worker's result replaces the uploaded original, strips source
 * metadata, and applies the source orientation.</p>
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record UploadRequest(
        @Nullable String permission,
        @Nullable String extension,
        @Nullable String desiredContentType,
        @Nullable Integer desiredBytes,
        @Nullable List<String> eagerTransformations,
        @Nullable String incomingTransformation,
        @Nullable Boolean async
) {
}
