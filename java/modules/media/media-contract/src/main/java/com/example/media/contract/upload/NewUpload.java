package com.example.media.contract.upload;

import com.example.media.contract.asset.AssetId;
import com.example.media.contract.transformation.TransformationVersionId;
import org.jspecify.annotations.Nullable;

import java.util.Objects;

/**
 * The data needed to register the final upload of a job.
 * Registration is atomic and cannot overwrite: the first insert under an upload key wins, and a
 * competing insert fails with {@link UploadKeyTakenException}.
 *
 * <p>The incoming transformation version is null when the uploaded original is the main asset.
 * The permission id records which issued permission produced the upload, when one was consumed.</p>
 */
public record NewUpload(
        UploadKey key,
        AssetId assetId,
        UploadVisibility visibility,
        @Nullable TransformationVersionId incomingTransformationVersionId,
        @Nullable UploadPermissionId uploadPermissionId
) {
    public NewUpload {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(assetId, "assetId");
        Objects.requireNonNull(visibility, "visibility");
    }

    /** A final upload whose main asset is the untransformed original. */
    public NewUpload(
            UploadKey key,
            AssetId assetId,
            UploadVisibility visibility,
            @Nullable UploadPermissionId uploadPermissionId
    ) {
        this(key, assetId, visibility, null, uploadPermissionId);
    }
}