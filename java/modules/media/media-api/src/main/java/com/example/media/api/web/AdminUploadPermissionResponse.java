package com.example.media.api.web;

import com.example.media.contract.upload.UploadId;

import java.time.Instant;

/**
 * An issued upload permission: the upload id it authorizes (the upload's one identity) and the raw
 * bearer token. {@code permission} is returned exactly once, so the caller must keep it.
 */
public record AdminUploadPermissionResponse(
        UploadId uploadId,
        String permission,
        Instant expiresAt,
        int maxUses
) {
}
