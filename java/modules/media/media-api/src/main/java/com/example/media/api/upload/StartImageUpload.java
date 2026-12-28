package com.example.media.api.upload;

import com.example.media.contract.port.AsyncImageTransformer;
import com.example.media.contract.port.ImageTransformer;
import com.example.media.contract.port.TransformationCatalog;
import com.example.media.contract.transformation.ImageTransformationSpec;
import com.example.media.contract.worker.ImageTransformCommand;
import com.example.media.contract.worker.ImageTransformResult;
import com.example.media.contract.worker.PlannedImageOutput;
import io.micrometer.observation.ObservationRegistry;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

import java.io.InputStream;
import java.time.Clock;

/** The start-image-upload use case: the shared {@link StartMediaUpload} algorithm with the image pipeline. */
@Service
public class StartImageUpload {
    private final StartMediaUpload<ImageTransformationSpec, PlannedImageOutput, ImageTransformCommand, ImageTransformResult> start;

    public StartImageUpload(
            TransformationCatalog transformationCatalog,
            ImageTransformer imageTransformer,
            AsyncImageTransformer asyncImageTransformer,
            CompleteMediaUpload completeMediaUpload,
            FailMediaUpload failMediaUpload,
            UploadPreparation uploadPreparation,
            Clock clock,
            MediaUploadMetrics metrics,
            ObservationRegistry observations
    ) {
        this.start = new StartMediaUpload<>(
                transformationCatalog,
                failMediaUpload,
                uploadPreparation,
                completeMediaUpload,
                new ImageMediaPipeline(imageTransformer, asyncImageTransformer, completeMediaUpload),
                clock,
                metrics,
                observations);
    }

    public StartMediaUpload.StartResult start(
            StartMediaUpload.Request request, InputStream content, long bytes, @Nullable String contentType) {
        return start.start(request, content, bytes, contentType);
    }
}
