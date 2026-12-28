package com.example.media.api.upload;

import com.example.media.contract.port.AsyncVideoTransformer;
import com.example.media.contract.port.TransformationCatalog;
import com.example.media.contract.port.VideoTransformer;
import com.example.media.contract.transformation.VideoTransformationSpec;
import com.example.media.contract.worker.PlannedVideoOutput;
import com.example.media.contract.worker.VideoTransformCommand;
import com.example.media.contract.worker.VideoTransformResult;
import io.micrometer.observation.ObservationRegistry;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

import java.io.InputStream;
import java.time.Clock;

/** The start-video-upload use case: the shared {@link StartMediaUpload} algorithm with the video pipeline. */
@Service
public class StartVideoUpload {
    private final StartMediaUpload<VideoTransformationSpec, PlannedVideoOutput, VideoTransformCommand, VideoTransformResult> start;

    public StartVideoUpload(
            TransformationCatalog transformationCatalog,
            VideoTransformer videoTransformer,
            AsyncVideoTransformer asyncVideoTransformer,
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
                new VideoMediaPipeline(videoTransformer, asyncVideoTransformer, completeMediaUpload),
                clock,
                metrics,
                observations);
    }

    public StartMediaUpload.StartResult start(
            StartMediaUpload.Request request, InputStream content, long bytes, @Nullable String contentType) {
        return start.start(request, content, bytes, contentType);
    }
}
