package com.example.media.contract.upload;

import com.example.media.contract.asset.AssetId;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * One try at producing the final upload of a process.
 * Attempt records are kept after failure; they are small and interfere with nothing.
 *
 * <p>{@link #originalAssetId} is cleared when the periodic asset cleanup deletes the registration
 * of the attempt's original asset: an upload that stayed in the finalizing state past the maximum
 * finalization duration is treated as a failed upload. The attempt row itself stays as the history
 * of the key.</p>
 */
public record UploadAttempt(
        AttemptId id,
        UploadKey key,
        @Nullable AssetId originalAssetId,
        List<String> eagerTransformationNames,
        @Nullable String incomingTransformationName,
        UploadVisibility visibility,
        UploadAttemptStatus status,
        Instant createdAt,
        @Nullable Instant finishedAt
) {
    public UploadAttempt {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(eagerTransformationNames, "eagerTransformationNames");
        eagerTransformationNames = List.copyOf(eagerTransformationNames);
        Objects.requireNonNull(visibility, "visibility");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(createdAt, "createdAt");
    }
}