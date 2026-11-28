package com.example.media.api.worker;

import com.example.media.contract.port.ImageTransformer;
import com.example.media.contract.worker.ImageTransformCommand;
import com.example.media.contract.worker.ImageTransformResult;
import com.example.media.contract.worker.WorkerMedia;
import org.jspecify.annotations.NullMarked;
import org.springframework.core.retry.RetryTemplate;
import org.springframework.web.client.RestClient;

/**
 * The blocking {@link ImageTransformer} port over HTTP: the image worker's transform endpoint,
 * through the shared {@link HttpTransformClient}.
 */
@NullMarked
public final class HttpImageTransformer
        extends HttpTransformClient<ImageTransformCommand, ImageTransformResult>
        implements ImageTransformer {

    /** The client must target one image worker's base URL. */
    public HttpImageTransformer(RestClient restClient, RetryTemplate retryTemplate) {
        super(restClient, retryTemplate, WorkerMedia.IMAGE.transformPath(), ImageTransformResult.class);
    }

    @Override
    public ImageTransformResult transform(ImageTransformCommand command) {
        return send(command);
    }
}
