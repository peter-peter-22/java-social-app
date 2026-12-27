package com.example.media.api.security;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.nio.charset.StandardCharsets;
import java.security.PublicKey;
import java.time.Duration;
import java.util.Base64;

/**
 * The upload permission settings ({@code media.upload-permission}): whether an upload must present
 * a permission, the issuance limits, and the Ed25519 keys that sign and verify the permission
 * tokens.
 *
 * <p>Every deployment that verifies permissions carries the public keys: {@link #publicKey()} of
 * the current {@link #keyId()}, plus the optional {@link #previousKeyId()}/
 * {@link #previousPublicKey()} pair of a rotation. A deployment that issues permissions (the media
 * admin {@code /api/admin/upload-permission} endpoint) also carries the {@link #privateKey()}: the
 * 32-byte Ed25519 seed of the current key. The JDK cannot derive the public half from the seed, so
 * both are configured and startup checks that the private key matches the public key.</p>
 *
 * <p>The raw keys are base64: a private key decodes to exactly 32 bytes (the seed), a public key
 * to exactly 32 bytes (the compressed point). A malformed key fails startup. Key rotation keeps
 * the previous public key as an overlap: new tokens are signed with the current key and both
 * public keys verify outstanding tokens. The previous pair is set together and its id must differ
 * from the current one. Clock skew is the tolerance for clock difference between the issuing and
 * verifying hosts.</p>
 */
@ConfigurationProperties(prefix = "media.upload-permission")
@NullMarked
public record UploadPermissionProperties(
        @DefaultValue("true") boolean required,
        @DefaultValue("10m") Duration defaultTtl,
        @DefaultValue("1h") Duration maxTtl,
        @DefaultValue("1") int defaultMaxUses,
        @DefaultValue("3") int maxUses,
        @DefaultValue("k1") String keyId,
        @Nullable String privateKey,
        String publicKey,
        @Nullable String previousKeyId,
        @Nullable String previousPublicKey,
        @DefaultValue("5s") Duration clockSkew
) {
    public static final int HARD_MAX_USES = 3;

    /** The message the startup check signs with the private key and verifies with the public key. */
    private static final byte[] KEY_CHECK_MESSAGE =
            "media.upload-permission.key-check".getBytes(StandardCharsets.UTF_8);

    public UploadPermissionProperties {
        if (defaultTtl.isZero() || defaultTtl.isNegative())
            throw new IllegalArgumentException("default-ttl must be positive: " + defaultTtl);
        if (maxTtl.compareTo(defaultTtl) < 0)
            throw new IllegalArgumentException("max-ttl must not be shorter than default-ttl: " + maxTtl);
        if (defaultMaxUses <= 0)
            throw new IllegalArgumentException("default-max-uses must be positive: " + defaultMaxUses);
        if (maxUses < defaultMaxUses)
            throw new IllegalArgumentException("max-uses must not be smaller than default-max-uses: " + maxUses);
        if (maxUses > HARD_MAX_USES)
            throw new IllegalArgumentException("max-uses must not exceed " + HARD_MAX_USES + ": " + maxUses);
        if (keyId.isBlank())
            throw new IllegalArgumentException("media.upload-permission.key-id must not be blank");
        privateKey = blankToNull(privateKey);
        previousKeyId = blankToNull(previousKeyId);
        previousPublicKey = blankToNull(previousPublicKey);

        var currentPublicKey = decodePublicKey(publicKey, "media.upload-permission.public-key");
        if (privateKey != null) {
            var privateKeyObject = Ed25519Keys.privateKeyFromSeed(
                    decodeSeed(privateKey, "media.upload-permission.private-key"));
            if (!Ed25519Keys.verify(currentPublicKey, KEY_CHECK_MESSAGE,
                    Ed25519Keys.sign(privateKeyObject, KEY_CHECK_MESSAGE)))
                throw new IllegalArgumentException(
                        "media.upload-permission.private-key does not match the configured public-key");
        }
        if ((previousKeyId == null) != (previousPublicKey == null))
            throw new IllegalArgumentException(
                    "media.upload-permission.previous-key-id and previous-public-key must be set together");
        if (previousKeyId != null) {
            if (previousKeyId.equals(keyId))
                throw new IllegalArgumentException(
                        "media.upload-permission.previous-key-id must differ from the current key-id: " + keyId);
            decodePublicKey(previousPublicKey, "media.upload-permission.previous-public-key");
        }
        if (clockSkew.isNegative())
            throw new IllegalArgumentException("media.upload-permission.clock-skew must not be negative: " + clockSkew);
    }

    /**
     * Whether this deployment holds the signing seed and can issue permissions. A verifier-only
     * deployment leaves the private key out and only verifies outstanding tokens.
     */
    public boolean issuanceEnabled() {
        return privateKey != null;
    }

    /** The verifying public key (base64) for the key id: the current key or the previous one. */
    public @Nullable String publicKeyFor(String keyId) {
        if (this.keyId.equals(keyId))
            return publicKey;
        if (previousKeyId != null && previousKeyId.equals(keyId))
            return previousPublicKey;
        return null;
    }

    private static PublicKey decodePublicKey(String encoded, String property) {
        var raw = decodeBase64(encoded, property);
        if (raw.length != 32)
            throw new IllegalArgumentException(
                    property + " must decode to a 32-byte Ed25519 public key, got " + raw.length);
        return Ed25519Keys.publicKeyFromRaw(raw);
    }

    private static byte[] decodeSeed(String encoded, String property) {
        var raw = decodeBase64(encoded, property);
        if (raw.length != 32)
            throw new IllegalArgumentException(
                    property + " must decode to a 32-byte Ed25519 seed, got " + raw.length);
        return raw;
    }

    private static byte[] decodeBase64(@Nullable String encoded, String property) {
        if (encoded == null)
            throw new IllegalArgumentException(property + " is required");
        try {
            return Base64.getDecoder().decode(encoded);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(property + " must be valid base64", e);
        }
    }

    private static @Nullable String blankToNull(@Nullable String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
