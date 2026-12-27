package com.example.media.api.web;

import com.example.media.contract.upload.UploadId;

import java.time.Instant;

/**
 * An issued download permission for one file (the original or one named variant) of a finalized
 * upload. The {@code signature}, {@code expires}, and {@code keyId} are the {@code s}, {@code e},
 * and {@code k} query parameters of a read URL, and {@code version} is its version path segment.
 * {@code uploadId} is the finalized upload the token is bound to and the identity in the read URL.
 * The token is not encrypted: the claims are public and the HMAC signature prevents tampering.
 * There is intentionally no revocation: the token stays valid until it expires.
 */
public record AdminDownloadPermissionResponse(
        UploadId uploadId,
        String version,
        Instant expiresAt,
        long expires,
        String signature,
        String keyId
) {
}
