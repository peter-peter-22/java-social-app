package com.example.social.api.security;

import org.jspecify.annotations.NullMarked;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * The registry key of an opaque single-use token: the SHA-256 of the raw token as lowercase hex.
 *
 * <p>Issuance hashes the token it hands out and enforcement hashes the token it accepts, and both
 * go through this one place (the media-api {@code UploadTokenHash} pattern). Hashing protects
 * against a DB leak, not against prediction: prediction is prevented by the token's 256 bits of
 * {@code SecureRandom} entropy, so no HMAC secret is needed.</p>
 */
@NullMarked
public final class TokenHash {
    private TokenHash() {
    }

    public static String of(String token) {
        try {
            var digest = MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }
}

