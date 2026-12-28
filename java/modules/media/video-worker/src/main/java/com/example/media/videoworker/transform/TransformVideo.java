package com.example.media.videoworker.transform;

import com.example.media.contract.worker.CompletedVideoOutput;
import com.example.media.contract.worker.VideoTransformCommand;
import com.example.media.contract.worker.VideoTransformResult;
import com.example.media.worker.TransformMedia;
import com.example.media.worker.spring.TransformObserver;
import org.jspecify.annotations.NullMarked;

/**
 * The video transform use case of the worker: it runs the shared {@link TransformMedia} algorithm
 * over the video processing port and reports the produced files in the contract's video shape.
 *
 * <p>All the lifecycle rules — fresh asset ids per execution, temporary result objects, the work
 * directory cleanup — are the shared algorithm's. This class only maps the neutral result to the
 * video records the API registers; an HLS output reports its master playlist as the entry point and
 * every playlist and segment as an object. The shared {@link TransformObserver} supplies the span,
 * metrics, logs, and MDC of the transform.</p>
 */
@NullMarked
public class TransformVideo {

    private final TransformMedia transformMedia;
    private final VideoProcessing videoProcessing;
    private final TransformObserver observer;

    public TransformVideo(
            TransformMedia transformMedia,
            VideoProcessing videoProcessing,
            TransformObserver observer) {
        this.transformMedia = transformMedia;
        this.videoProcessing = videoProcessing;
        this.observer = observer;
    }

    /** Runs one transform command and reports the produced outputs and the source metadata. */
    public VideoTransformResult transform(VideoTransformCommand command) {
        return observer.observe(command, () -> {
            var outcome = transformMedia.transform(command, videoProcessing);
            var outputs = outcome.outputs().stream()
                    .map(output -> new CompletedVideoOutput(
                            output.assetId(),
                            output.prefix(),
                            output.entryPoint(),
                            output.objects(),
                            output.bytes(),
                            output.contentType(),
                            output.metadata()))
                    .toList();
            return new VideoTransformResult(command.job(), outputs, outcome.sourceMetadata());
        });
    }
}
