package com.example.media.api.upload;

import com.example.media.contract.asset.AssetPlacement;
import com.example.media.contract.format.ImageInputFormats;
import com.example.media.contract.object.ObjectRef;
import com.example.media.contract.port.AsyncImageTransformer;
import com.example.media.contract.port.ImageTransformer;
import com.example.media.contract.transformation.ImageTransformationSpec;
import com.example.media.contract.transformation.NamedTransformation;
import com.example.media.contract.upload.AttemptId;
import com.example.media.contract.upload.Upload;
import com.example.media.contract.worker.ImageTransformCommand;
import com.example.media.contract.worker.ImageTransformResult;
import com.example.media.contract.worker.PlannedImageOutput;
import com.example.media.contract.worker.WorkerMedia;
import org.jspecify.annotations.Nullable;

import java.util.List;

/** The image kind of the upload algorithm: libvips results, the image worker, the image protocol. */
final class ImageMediaPipeline implements MediaPipeline<
        ImageTransformationSpec,
        PlannedImageOutput,
        ImageTransformCommand,
        ImageTransformResult> {

    private final ImageTransformer imageTransformer;
    private final AsyncImageTransformer asyncImageTransformer;
    private final CompleteMediaUpload completeMediaUpload;

    ImageMediaPipeline(
            ImageTransformer imageTransformer,
            AsyncImageTransformer asyncImageTransformer,
            CompleteMediaUpload completeMediaUpload
    ) {
        this.imageTransformer = imageTransformer;
        this.asyncImageTransformer = asyncImageTransformer;
        this.completeMediaUpload = completeMediaUpload;
    }

    @Override
    public WorkerMedia media() {
        return WorkerMedia.IMAGE;
    }

    @Override
    public void validateFile(UploadPreparation.ValidatedFile file) {
        ImageInputFormats.requireFile(file.extension(), file.contentType());
    }

    @Override
    public ImageTransformationSpec requireSpec(NamedTransformation transformation) {
        if (!(transformation.spec() instanceof ImageTransformationSpec spec))
            throw new IllegalArgumentException(
                    "the transformation is not an image transformation: " + transformation.name());
        return spec;
    }

    @Override
    public PlannedImageOutput plannedOutput(
            @Nullable String transformationName, AssetPlacement placement, ImageTransformationSpec spec) {
        return new PlannedImageOutput(transformationName, placement, spec);
    }

    @Override
    public ImageTransformCommand command(
            AttemptId attemptId, ObjectRef source, List<PlannedImageOutput> outputs) {
        return new ImageTransformCommand(attemptId, source, outputs);
    }

    @Override
    public ImageTransformResult transform(ImageTransformCommand command) {
        return imageTransformer.transform(command);
    }

    @Override
    public void transformAsync(ImageTransformCommand command) {
        asyncImageTransformer.transformAsync(command);
    }

    @Override
    public Upload complete(AttemptId attemptId, ImageTransformResult result) {
        return completeMediaUpload.complete(attemptId, result);
    }
}
