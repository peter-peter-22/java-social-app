package com.example.media.imageworker.transform;

import com.example.media.contract.worker.CompletedImageOutput;
import com.example.media.contract.worker.ImageTransformCommand;
import com.example.media.contract.worker.ImageTransformResult;
import com.example.media.worker.TransformMedia;
import com.example.media.worker.spring.TransformObserver;
import org.jspecify.annotations.NullMarked;

/**
 * The image transform use case of the worker: it runs the shared {@link TransformMedia} algorithm
 * over the image processing port and reports the produced files in the contract's image shape.
 *
 * <p>All the lifecycle rules — fresh asset ids per execution, temporary result objects, the work
 * directory cleanup — are the shared algorithm's. This class only maps the neutral result to the
 * image records the API registers; the shared {@link TransformObserver} supplies the span, metrics,
 * logs, and MDC of the transform.</p>
 */
@NullMarked
public class TransformImage {

    private final TransformMedia transformMedia;
    private final ImageProcessing imageProcessing;
    private final TransformObserver observer;

    public TransformImage(
            TransformMedia transformMedia,
            ImageProcessing imageProcessing,
            TransformObserver observer) {
        this.transformMedia = transformMedia;
        this.imageProcessing = imageProcessing;
        this.observer = observer;
    }

    /** Runs one transform command and reports the produced outputs and the source dimensions. */
    public ImageTransformResult transform(ImageTransformCommand command) {
        return observer.observe(command, () -> {
            var outcome = transformMedia.transform(command, imageProcessing);
            var outputs = outcome.outputs().stream()
                    .map(output -> new CompletedImageOutput(
                            output.assetId(),
                            output.prefix(),
                            output.entryPoint(),
                            output.objects(),
                            output.bytes(),
                            output.contentType(),
                            output.metadata()))
                    .toList();
            return new ImageTransformResult(command.job(), outputs, outcome.sourceMetadata());
        });
    }
}
