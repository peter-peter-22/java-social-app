package com.example.media.api.web;

import java.time.Instant;

/**
 * An issued download permission. The {@code signature}, {@code expires}, and {@code keyId} are the
 * {@code s}, {@code e}, and {@code k} query parameters of a read URL, and {@code version} is its
 * version path segment; {@code pathPrefix} is the CDN path prefix the token authorizes. The token is
 * not encrypted: the claims are public and the HMAC signature prevents tampering.
 */
public record AdminDownloadPermissionResponse(
        String uploadKey,
        String version,
        Instant expiresAt,
        long expires,
        String signature,
        String keyId,
        String pathPrefix
) {
}