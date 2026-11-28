package com.example.media.contract.worker;

import com.example.media.contract.asset.VideoMetadata;
import com.example.media.contract.upload.AttemptId;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Objects;

/**
 * What the video worker produced for one attempt.
 * Reports metadata and the object list only: the API registers rows, changes lifetimes, and
 * finalizes the attempt.
 */
public record VideoTransformResult(
        AttemptId attemptId,
        List<CompletedVideoOutput> outputs,
        @Nullable VideoMetadata sourceMetadata
) implements TransformResult<CompletedVideoOutput> {
    public VideoTransformResult {
        Objects.requireNonNull(attemptId, "attemptId");
        Objects.requireNonNull(outputs, "outputs");
        outputs = List.copyOf(outputs);
    }
}
