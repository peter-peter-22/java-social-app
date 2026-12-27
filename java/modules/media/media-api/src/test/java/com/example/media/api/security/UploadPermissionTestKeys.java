package com.example.media.api.security;

import org.jspecify.annotations.Nullable;

import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.security.interfaces.EdECPrivateKey;
import java.time.Duration;
import java.util.Arrays;
import java.util.Base64;

/**
 * Generates Ed25519 key material for the tests: the raw 32-byte seed and the 32-byte compressed
 * public point, base64, in the configuration shape of {@link UploadPermissionProperties}.
 */
final class UploadPermissionTestKeys {
    private static final String ALGORITHM = "Ed25519";
    private static final Duration DEFAULT_TTL = Duration.ofMinutes(10);
    private static final Duration MAX_TTL = Duration.ofHours(1);
    private static final Duration CLOCK_SKEW = Duration.ofSeconds(5);

    private UploadPermissionTestKeys() {
    }

    /** One generated key pair: the signing seed and the verifying public key. */
    record Key(String seed, String publicKey) {
    }

    static Key generate() {
        try {
            var pair = KeyPairGenerator.getInstance(ALGORITHM).generateKeyPair();
            var seed = ((EdECPrivateKey) pair.getPrivate()).getBytes().orElseThrow();
            var encoded = pair.getPublic().getEncoded();
            var publicKey = Arrays.copyOfRange(encoded, encoded.length - 32, encoded.length);
            return new Key(base64(seed), base64(publicKey));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Ed25519 is not available", e);
        }
    }

    /** An issuing deployment: it holds the seed and the matching public key. */
    static UploadPermissionProperties issuing(String keyId, Key current) {
        return new UploadPermissionProperties(true, DEFAULT_TTL, MAX_TTL, 1, 3,
                keyId, current.seed(), current.publicKey(), null, null, CLOCK_SKEW);
    }

    /** An issuing deployment in the middle of a rotation: current signs, previous still verifies. */
    static UploadPermissionProperties issuing(
            String keyId, Key current, String previousKeyId, Key previous) {
        return new UploadPermissionProperties(true, DEFAULT_TTL, MAX_TTL, 1, 3,
                keyId, current.seed(), current.publicKey(),
                previousKeyId, previous.publicKey(), CLOCK_SKEW);
    }

    /** A verifier-only deployment: it holds only the public keys of the current and previous key. */
    static UploadPermissionProperties verifying(
            boolean required, String keyId, Key current, @Nullable String previousKeyId, @Nullable Key previous) {
        return new UploadPermissionProperties(required, DEFAULT_TTL, MAX_TTL, 1, 3,
                keyId, null, current.publicKey(),
                previousKeyId, previous == null ? null : previous.publicKey(), CLOCK_SKEW);
    }

    private static String base64(byte[] bytes) {
        return Base64.getEncoder().encodeToString(bytes);
    }
}
