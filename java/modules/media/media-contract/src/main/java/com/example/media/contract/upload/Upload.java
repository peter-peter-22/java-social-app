package com.example.media.contract.upload;

import com.example.media.contract.asset.AssetId;
import com.example.media.contract.transformation.TransformationVersionId;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.Objects;

/**
 * A finalized upload: the durable result of a successful attempt.
 * References its asset by id instead of embedding it; joins are a query-side concern.
 *
 * <p>The upload id is the upload's primary key and its only identity; there is no client-chosen
 * key.</p>
 *
 * <p>{@code incomingTransformationVersionId} pins the transformation that produced the main
 * asset when the upload requested an incoming transformation. It is null for an untransformed
 * original, so historical display metadata can identify the exact transformation version without
 * relying on the catalog's current version.</p>
 */
public record Upload(
        UploadId id,
        AssetId assetId,
        UploadVisibility visibility,
        @Nullable TransformationVersionId incomingTransformationVersionId,
        Instant createdAt
) {
    public Upload {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(assetId, "assetId");
        Objects.requireNonNull(visibility, "visibility");
        Objects.requireNonNull(createdAt, "createdAt");
    }

    /** An upload whose main asset is the untransformed original. */
    public Upload(
            UploadId id,
            AssetId assetId,
            UploadVisibility visibility,
            Instant createdAt
    ) {
        this(id, assetId, visibility, null, createdAt);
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