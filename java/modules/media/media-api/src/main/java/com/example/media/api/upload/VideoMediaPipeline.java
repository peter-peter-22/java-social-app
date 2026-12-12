package com.example.media.api.upload;

import com.example.media.contract.asset.AssetPlacement;
import com.example.media.contract.format.VideoInputFormats;
import com.example.media.contract.object.ObjectRef;
import com.example.media.contract.port.AsyncVideoTransformer;
import com.example.media.contract.port.VideoTransformer;
import com.example.media.contract.transformation.NamedTransformation;
import com.example.media.contract.transformation.VideoTransformationSpec;
import com.example.media.contract.upload.AttemptId;
import com.example.media.contract.upload.Upload;
import com.example.media.contract.worker.PlannedVideoOutput;
import com.example.media.contract.worker.VideoTransformCommand;
import com.example.media.contract.worker.VideoTransformResult;
import com.example.media.contract.worker.WorkerMedia;
import org.jspecify.annotations.Nullable;

import java.util.List;

/**
 * The video kind of the upload algorithm: ffmpeg results, the video worker, the video original
 * protocol. A transformed result's protocol (VIDEO for MP4, HLS_CMAF for a playlist) is derived from
 * its encoding at finalize.
 */
final class VideoMediaPipeline implements MediaPipeline<
        VideoTransformationSpec,
        PlannedVideoOutput,
        VideoTransformCommand,
        VideoTransformResult> {

    private final VideoTransformer videoTransformer;
    private final AsyncVideoTransformer asyncVideoTransformer;
    private final CompleteMediaUpload completeMediaUpload;

    VideoMediaPipeline(
            VideoTransformer videoTransformer,
            AsyncVideoTransformer asyncVideoTransformer,
            CompleteMediaUpload completeMediaUpload
    ) {
        this.videoTransformer = videoTransformer;
        this.asyncVideoTransformer = asyncVideoTransformer;
        this.completeMediaUpload = completeMediaUpload;
    }

    @Override
    public WorkerMedia media() {
        return WorkerMedia.VIDEO;
    }

    @Override
    public void validateFile(UploadPreparation.ValidatedFile file) {
        VideoInputFormats.requireFile(file.extension(), file.contentType());
    }

    @Override
    public VideoTransformationSpec requireSpec(NamedTransformation transformation) {
        if (!(transformation.spec() instanceof VideoTransformationSpec spec))
            throw new IllegalArgumentException(
                    "the transformation is not a video transformation: " + transformation.name());
        return spec;
    }

    @Override
    public PlannedVideoOutput plannedOutput(
            @Nullable String transformationName, AssetPlacement placement, VideoTransformationSpec spec) {
        return new PlannedVideoOutput(transformationName, placement, spec);
    }

    @Override
    public VideoTransformCommand command(
            AttemptId attemptId, ObjectRef source, List<PlannedVideoOutput> outputs) {
        return new VideoTransformCommand(attemptId, source, outputs);
    }

    @Override
    public VideoTransformResult transform(VideoTransformCommand command) {
        return videoTransformer.transform(command);
    }

    @Override
    public void transformAsync(VideoTransformCommand command) {
        asyncVideoTransformer.transformAsync(command);
    }

    @Override
    public Upload complete(AttemptId attemptId, VideoTransformResult result) {
        return completeMediaUpload.complete(attemptId, result);
    }
}
