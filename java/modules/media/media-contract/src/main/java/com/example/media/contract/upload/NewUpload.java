package com.example.media.contract.upload;

import com.example.media.contract.asset.AssetId;
import com.example.media.contract.transformation.TransformationVersionId;
import org.jspecify.annotations.Nullable;

import java.util.Objects;

/**
 * The data needed to register the final upload of an attempt.
 * Registration is atomic and cannot overwrite: the key must be free and the attempt must still
 * be the process's active one.
 *
 * <p>The incoming transformation version is null when the uploaded original is the main asset.
 * When an incoming transformation produced the main asset, its resolved version is pinned here.</p>
 */
public record NewUpload(
        UploadKey key,
        AttemptId attemptId,
        AssetId assetId,
        UploadVisibility visibility,
        @Nullable TransformationVersionId incomingTransformationVersionId
) {
    public NewUpload {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(attemptId, "attemptId");
        Objects.requireNonNull(assetId, "assetId");
        Objects.requireNonNull(visibility, "visibility");
    }

    /** A final upload whose main asset is the untransformed original. */
    public NewUpload(
            UploadKey key,
            AttemptId attemptId,
            AssetId assetId,
            UploadVisibility visibility
    ) {
        this(key, attemptId, assetId, visibility, null);
    }
}