package com.example.media.contract.upload;

import com.example.media.contract.asset.AssetId;
import com.example.media.contract.transformation.TransformationVersionId;
import org.jspecify.annotations.Nullable;

import java.util.Objects;

/**
 * The data needed to register the final upload of a job.
 * Registration is atomic and cannot overwrite: the job's upload id is the primary key of the
 * upload row, so the first insert wins and a competing insert fails with
 * {@link UploadIdTakenException}. The row is home in the accepting region; the asset key is the
 * composite {@code (region, assetId)}.
 *
 * <p>The incoming transformation version is null when the uploaded original is the main asset.</p>
 */
public record NewUpload(
        UploadId uploadId,
        String region,
        AssetId assetId,
        UploadVisibility visibility,
        @Nullable TransformationVersionId incomingTransformationVersionId
) {
    public NewUpload {
        Objects.requireNonNull(uploadId, "uploadId");
        Objects.requireNonNull(region, "region");
        Objects.requireNonNull(assetId, "assetId");
        Objects.requireNonNull(visibility, "visibility");
    }

    /** A final upload whose main asset is the untransformed original. */
    public NewUpload(
            UploadId uploadId,
            String region,
            AssetId assetId,
            UploadVisibility visibility
    ) {
        this(uploadId, region, assetId, visibility, null);
    }
}
