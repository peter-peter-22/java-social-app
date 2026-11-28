package com.example.media.api.upload;

import com.example.media.api.security.UploadPermissionValidator;
import com.example.media.contract.port.AsyncImageTransformer;
import com.example.media.contract.port.AssetStore;
import com.example.media.contract.port.ImageTransformer;
import com.example.media.contract.port.ObjectStore;
import com.example.media.contract.port.TransformationCatalog;
import com.example.media.contract.port.UploadRegistry;
import com.example.media.contract.transformation.ImageTransformationSpec;
import com.example.media.contract.worker.ImageTransformCommand;
import com.example.media.contract.worker.ImageTransformResult;
import com.example.media.contract.worker.PlannedImageOutput;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.InputStream;

/**
 * The start-image-upload use case: the shared {@link StartMediaUpload} algorithm with the image
 * pipeline (the image worker, the libvips results, the image protocol). The endpoint keeps its own
 * name so the image path stays explicit; the video path is {@link StartVideoUpload}.
 */
@Service
public class StartImageUpload {

    private final StartMediaUpload<
            ImageTransformationSpec,
            PlannedImageOutput,
            ImageTransformCommand,
            ImageTransformResult> start;

    public StartImageUpload(
            UploadRegistry uploadRegistry,
            AssetStore assetStore,
            TransformationCatalog transformationCatalog,
            ObjectStore objectStore,
            ImageTransformer imageTransformer,
            AsyncImageTransformer asyncImageTransformer,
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
                new ImageMediaPipeline(imageTransformer, asyncImageTransformer, completeMediaUpload));
    }

    /** Starts the upload of one image and returns how it was accepted. */
    public StartMediaUpload.StartResult start(
            StartMediaUpload.Request request, InputStream content, long bytes, @Nullable String contentType) {
        return start.start(request, content, bytes, contentType);
    }
}
