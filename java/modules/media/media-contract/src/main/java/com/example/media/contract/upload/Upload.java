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
 * key. The upload row is home in one region; its asset is addressed by the region-qualified
 * {@code (region, assetId)} key, because asset ids are only unique inside a region.</p>
 *
 * <p>{@code incomingTransformationVersionId} pins the transformation that produced the main
 * asset when the upload requested an incoming transformation. It is null for an untransformed
 * original, so historical display metadata can identify the exact transformation version without
 * relying on the catalog's current version.</p>
 */
public record Upload(
        UploadId id,
        String region,
        AssetId assetId,
        UploadVisibility visibility,
        @Nullable TransformationVersionId incomingTransformationVersionId,
        Instant createdAt
) {
    public Upload {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(region, "region");
        Objects.requireNonNull(assetId, "assetId");
        Objects.requireNonNull(visibility, "visibility");
        Objects.requireNonNull(createdAt, "createdAt");
    }

    /** An upload whose main asset is the untransformed original. */
    public Upload(
            UploadId id,
            String region,
            AssetId assetId,
            UploadVisibility visibility,
            Instant createdAt
    ) {
        this(id, region, assetId, visibility, null, createdAt);
    }
}
