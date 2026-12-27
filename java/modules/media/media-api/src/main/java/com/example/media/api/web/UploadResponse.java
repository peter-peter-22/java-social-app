package com.example.media.api.web;

import com.example.media.contract.upload.UploadId;
import org.jspecify.annotations.Nullable;

import java.time.Instant;

/**
 * The answer of an upload: which upload was accepted (its one identity), when, and whether it is
 * processed synchronously. {@code async} true means the eager and incoming transformations run on
 * the queue and the upload does not exist yet, so the client cannot read it immediately.
 * {@code version} is the original file's read cache version (its asset creation instant as epoch
 * millis); it is null for an async acceptance because the upload does not exist yet.
 */
public record UploadResponse(
        UploadId uploadId,
        Instant createdAt,
        boolean async,
        @Nullable String version
) {
}
