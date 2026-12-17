package com.example.media.contract.worker;

import com.example.media.contract.asset.VideoMetadata;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Objects;

/**
 * What a video worker produced for one upload execution.
 * Reports the job context and outputs only: the API registers rows, changes lifetimes, and
 * finalizes the upload.
 */
public record VideoTransformResult(
        UploadJobContext job,
        List<CompletedVideoOutput> outputs,
        @Nullable VideoMetadata sourceMetadata
) implements TransformResult<CompletedVideoOutput> {
    public VideoTransformResult {
        Objects.requireNonNull(job, "job");
        Objects.requireNonNull(outputs, "outputs");
        outputs = List.copyOf(outputs);
    }
}
