package com.example.social.api.media;

import org.jspecify.annotations.NullMarked;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/**
 * The per-user upload-permission issuance quota ({@code social.upload-quota}).
 *
 * <p>Issuance receipts are counted in a durable sliding window in the social database. Counting
 * issued permissions (not only confirmed uploads) stops a user from hoarding tokens or repeatedly
 * uploading without publishing. A per-purpose limit and a wider per-user limit together prevent
 * switching purposes to bypass the quota.</p>
 */
@ConfigurationProperties(prefix = "social.upload-quota")
@NullMarked
public record UploadQuotaProperties(
        @DefaultValue("true") boolean enabled,
        @DefaultValue("15m") Duration window,
        @DefaultValue("10") int maxPerPurpose,
        @DefaultValue("20") int maxPerUser
) {
    public UploadQuotaProperties {
        if (window.isNegative() || window.isZero())
            throw new IllegalArgumentException("social.upload-quota.window must be positive: " + window);
        if (maxPerPurpose < 1)
            throw new IllegalArgumentException(
                    "social.upload-quota.max-per-purpose must be positive: " + maxPerPurpose);
        if (maxPerUser < 1)
            throw new IllegalArgumentException(
                    "social.upload-quota.max-per-user must be positive: " + maxPerUser);
    }
}
