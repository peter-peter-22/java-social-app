package com.example.media.api.upload;

import com.example.media.api.security.UploadPermissionValidator;
import com.example.media.contract.port.AsyncVideoTransformer;
import com.example.media.contract.port.AssetStore;
import com.example.media.contract.port.ObjectStore;
import com.example.media.contract.port.TransformationCatalog;
import com.example.media.contract.port.UploadRegistry;
import com.example.media.contract.port.VideoTransformer;
import com.example.media.contract.transformation.VideoTransformationSpec;
import com.example.media.contract.worker.PlannedVideoOutput;
import com.example.media.contract.worker.VideoTransformCommand;
import com.example.media.contract.worker.VideoTransformResult;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.InputStream;

/**
 * The start-video-upload use case: the shared {@link StartMediaUpload} algorithm with the video
 * pipeline (the video worker, the ffmpeg results, the video original protocol). A video
 * transformation name that belongs to an image is rejected before anything is written, exactly like
 * the other way around.
 */
@Service
public class StartVideoUpload {

    private final StartMediaUpload<
            VideoTransformationSpec,
            PlannedVideoOutput,
            VideoTransformCommand,
            VideoTransformResult> start;

    public StartVideoUpload(
            UploadRegistry uploadRegistry,
            AssetStore assetStore,
            TransformationCatalog transformationCatalog,
            ObjectStore objectStore,
            VideoTransformer videoTransformer,
            AsyncVideoTransformer asyncVideoTransformer,
            CompleteMediaUpload completeMediaUpload,
            FailImageUpload failImageUpload,
            UploadPermissionValidator uploadPermissionValidator,
            TransactionTemplate transactions
    ) {
        this.start = new StartMediaUpload<>(
                uploadRegistry,
                assetStore,
                transformationCatalog,
                objectStore,
                completeMediaUpload,
                failImageUpload,
                uploadPermissionValidator,
                transactions,
                new VideoMediaPipeline(videoTransformer, asyncVideoTransformer, completeMediaUpload));
    }

    /** Starts the upload of one video and returns how it was accepted. */
    public StartMediaUpload.StartResult start(
            StartMediaUpload.Request request, InputStream content, long bytes, @Nullable String contentType) {
        return start.start(request, content, bytes, contentType);
    }
}
