package com.example.media.api.web;

import java.time.Instant;
import java.util.UUID;

/**
 * An issued download permission for one file (the original or one named variant) of a finalized
 * upload. The {@code signature}, {@code expires}, and {@code keyId} are the {@code s}, {@code e},
 * and {@code k} query parameters of a read URL, and {@code version} is its version path segment.
 * {@code uploadId} is the finalized upload the token is bound to: the token stops verifying when
 * the upload row is deleted and the key is re-uploaded, even if the new file version collides
 * (same-millis recreate). The token is not encrypted: the claims are public and the HMAC signature
 * prevents tampering. There is intentionally no revocation: the token stays valid until it expires.
 */
public record AdminDownloadPermissionResponse(
        String uploadKey,
        UUID uploadId,
        String version,
        Instant expiresAt,
        long expires,
        String signature,
        String keyId
) {
}