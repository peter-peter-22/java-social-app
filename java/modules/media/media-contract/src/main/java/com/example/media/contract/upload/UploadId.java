package com.example.media.contract.upload;

import java.util.Objects;
import java.util.UUID;

/**
 * The identity of an upload: the one identity of the whole upload lifecycle.
 *
 * <p>It is generated when an upload permission is issued (or at upload start when no permission is
 * consumed) and carried unchanged through the permission token, the job context, the finalized
 * upload row (its primary key), the manifest, the outcome webhook, and every read, status, and
 * admin path. It is never derived from the content or the client, and never reused.</p>
 */
public record UploadId(UUID value) {
    public UploadId {
        Objects.requireNonNull(value, "value");
    }

    /** Generates a fresh upload id (UUIDv4). */
    public static UploadId generate() {
        return new UploadId(UUID.randomUUID());
    }
}