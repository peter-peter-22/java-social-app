package com.example.media.api.security;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;
import java.util.Base64;

/**
 * The upload permission settings ({@code media.upload-permission}): whether an upload must present
 * a permission, the issuance limits, and the HMAC signing keys.
 *
 * <p>The signing secret is base64 and must decode to at least 32 bytes, checked at startup so a
 * misconfigured deployment fails fast. Key rotation keeps the previous key id/secret as an overlap:
 * new tokens are signed with the current key and both keys verify outstanding tokens. Clock skew is
 * the tolerance for clock difference between the issuing and verifying hosts.</p>
 */
@ConfigurationProperties(prefix = "media.upload-permission")
@NullMarked
public record UploadPermissionProperties(
        @DefaultValue("true") boolean required,
        @DefaultValue("10m") Duration defaultTtl,
        @DefaultValue("1h") Duration maxTtl,
        @DefaultValue("1") int defaultMaxUses,
        @DefaultValue("3") int maxUses,
        String secret,
        @DefaultValue("k1") String keyId,
        @Nullable String previousKeyId,
        @Nullable String previousSecret,
        @DefaultValue("5s") Duration clockSkew
) {
    public static final int HARD_MAX_USES = 3;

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
        requireStrongSecret(secret, "media.upload-permission.secret");
        if (keyId.isBlank())
            throw new IllegalArgumentException("media.upload-permission.key-id must not be blank");
        previousKeyId = blankToNull(previousKeyId);
        previousSecret = blankToNull(previousSecret);
        if ((previousKeyId == null) != (previousSecret == null))
            throw new IllegalArgumentException(
                    "media.upload-permission.previous-key-id and previous-secret must be set together");
        if (previousKeyId != null) {
            if (previousKeyId.equals(keyId))
                throw new IllegalArgumentException(
                        "media.upload-permission.previous-key-id must differ from the current key-id: " + keyId);
            requireStrongSecret(previousSecret, "media.upload-permission.previous-secret");
        }
        if (clockSkew.isNegative())
            throw new IllegalArgumentException("media.upload-permission.clock-skew must not be negative: " + clockSkew);
    }

    /** The secret for the given key id: the current key or the previous one of a rotation. */
    public @Nullable String secretFor(String keyId) {
        if (this.keyId.equals(keyId))
            return secret;
        if (previousKeyId != null && previousKeyId.equals(keyId))
            return previousSecret;
        return null;
    }

    private static void requireStrongSecret(@Nullable String secret, String property) {
        if (secret == null)
            throw new IllegalArgumentException(property + " is required");
        byte[] key;
        try {
            key = Base64.getDecoder().decode(secret);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(property + " must be valid base64", e);
        }
        if (key.length < 32)
            throw new IllegalArgumentException(
                    property + " must decode to at least 32 bytes, got " + key.length);
    }

    private static @Nullable String blankToNull(@Nullable String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
