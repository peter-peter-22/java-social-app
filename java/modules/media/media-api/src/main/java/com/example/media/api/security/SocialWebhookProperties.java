package com.example.media.api.security;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;
import java.util.Base64;

/**
 * The optional social outcome webhook settings ({@code media.social-webhook}). When the URL is
 * blank, no terminal outcome webhook is sent. The signing secret protects the payload with the same
 * rotation rules as the other media credentials.
 */
@ConfigurationProperties(prefix = "media.social-webhook")
@NullMarked
public record SocialWebhookProperties(
        @Nullable String url,
        @Nullable String secret,
        @DefaultValue("k1") String keyId,
        @Nullable String previousKeyId,
        @Nullable String previousSecret,
        @DefaultValue("5s") Duration clockSkew,
        @DefaultValue("3") long maxRetries,
        @DefaultValue("200") long retryDelayMs,
        @DefaultValue("2000") long connectTimeoutMs,
        @DefaultValue("30000") long readTimeoutMs
) {
    public SocialWebhookProperties {
        url = blankToNull(url);
        secret = blankToNull(secret);
        previousKeyId = blankToNull(previousKeyId);
        previousSecret = blankToNull(previousSecret);
        if (url != null) {
            requireStrongSecret(secret, "media.social-webhook.secret");
            if (keyId.isBlank())
                throw new IllegalArgumentException("media.social-webhook.key-id must not be blank");
            if ((previousKeyId == null) != (previousSecret == null))
                throw new IllegalArgumentException(
                        "media.social-webhook.previous-key-id and previous-secret must be set together");
            if (previousKeyId != null) {
                if (previousKeyId.equals(keyId))
                    throw new IllegalArgumentException(
                            "media.social-webhook.previous-key-id must differ from the current key-id: " + keyId);
                requireStrongSecret(previousSecret, "media.social-webhook.previous-secret");
            }
        }
        if (clockSkew.isNegative())
            throw new IllegalArgumentException("media.social-webhook.clock-skew must not be negative: " + clockSkew);
        if (maxRetries < 0)
            throw new IllegalArgumentException("media.social-webhook.max-retries must not be negative: " + maxRetries);
    }

    public boolean enabled() {
        return url != null;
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
