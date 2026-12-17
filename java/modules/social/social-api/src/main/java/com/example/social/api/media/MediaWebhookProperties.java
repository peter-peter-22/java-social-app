package com.example.social.api.media;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;
import java.util.Base64;
import java.util.List;

/**
 * The media outcome webhook settings ({@code social.media-webhook}): the allowed caller addresses,
 * the HMAC signing keys, and the timestamp tolerance.
 */
@ConfigurationProperties(prefix = "social.media-webhook")
@NullMarked
public record MediaWebhookProperties(
        @DefaultValue({"127.0.0.1", "::1", "0:0:0:0:0:0:0:1"}) List<String> allowedCallers,
        String secret,
        @DefaultValue("k1") String keyId,
        @Nullable String previousKeyId,
        @Nullable String previousSecret,
        @DefaultValue("5s") Duration clockSkew
) {
    public MediaWebhookProperties {
        allowedCallers = allowedCallers == null ? List.of() : List.copyOf(allowedCallers);
        requireStrongSecret(secret, "social.media-webhook.secret");
        if (keyId.isBlank())
            throw new IllegalArgumentException("social.media-webhook.key-id must not be blank");
        previousKeyId = blankToNull(previousKeyId);
        previousSecret = blankToNull(previousSecret);
        if ((previousKeyId == null) != (previousSecret == null))
            throw new IllegalArgumentException(
                    "social.media-webhook.previous-key-id and previous-secret must be set together");
        if (previousKeyId != null) {
            if (previousKeyId.equals(keyId))
                throw new IllegalArgumentException(
                        "social.media-webhook.previous-key-id must differ from the current key-id: " + keyId);
            requireStrongSecret(previousSecret, "social.media-webhook.previous-secret");
        }
        if (clockSkew.isNegative())
            throw new IllegalArgumentException("social.media-webhook.clock-skew must not be negative: " + clockSkew);
    }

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
