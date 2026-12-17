package com.example.media.contract.worker;

import com.example.media.contract.asset.ImageMetadata;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Objects;

/**
 * What an image worker produced for one upload execution.
 * Reports the job context and outputs only: the API registers rows, changes lifetimes, and
 * finalizes the upload.
 */
public record ImageTransformResult(
        UploadJobContext job,
        List<CompletedImageOutput> outputs,
        @Nullable ImageMetadata sourceMetadata
) implements TransformResult<CompletedImageOutput> {
    public ImageTransformResult {
        Objects.requireNonNull(job, "job");
        Objects.requireNonNull(outputs, "outputs");
        outputs = List.copyOf(outputs);
    }
}