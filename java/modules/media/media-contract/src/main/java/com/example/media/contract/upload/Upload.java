package com.example.media.contract.upload;

import com.example.media.contract.asset.AssetId;

import java.time.Instant;
import java.util.Objects;

/**
 * A finalized upload: the durable result of a successful attempt.
 * References its asset by id instead of embedding it; joins are a query-side concern.
 */
public record Upload(
        UploadId id,
        UploadKey key,
        AssetId assetId,
        UploadVisibility visibility,
        Instant createdAt
) {
    public Upload {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(assetId, "assetId");
        Objects.requireNonNull(visibility, "visibility");
        Objects.requireNonNull(createdAt, "createdAt");
    }

    /**
     * The read cache version of this upload: its creation instant as decimal epoch milliseconds,
     * kept for history only. Download authorization and read URLs no longer use it: each file has
     * its own version from {@link com.example.media.contract.asset.Asset#version()}, and tokens bind
     * the upload id plus the file version. A replaced upload is a new row with a new
     * {@code createdAt}, so its version still changes.
     */
    @Deprecated(forRemoval = true)
    public String version() {
        return Long.toString(createdAt.toEpochMilli());
    }
}