package com.example.media.api.worker;

import com.example.media.contract.port.VideoTransformer;
import com.example.media.contract.worker.VideoTransformCommand;
import com.example.media.contract.worker.VideoTransformResult;
import com.example.media.contract.worker.WorkerMedia;
import org.jspecify.annotations.NullMarked;
import org.springframework.core.retry.RetryTemplate;
import org.springframework.web.client.RestClient;

/**
 * The blocking {@link VideoTransformer} port over HTTP: the video worker's transform endpoint,
 * through the shared {@link HttpTransformClient}.
 */
@NullMarked
public final class HttpVideoTransformer
        extends HttpTransformClient<VideoTransformCommand, VideoTransformResult>
        implements VideoTransformer {

    /** The client must target one video worker's base URL. */
    public HttpVideoTransformer(RestClient restClient, RetryTemplate retryTemplate) {
        super(restClient, retryTemplate, WorkerMedia.VIDEO.transformPath(), VideoTransformResult.class);
    }

    @Override
    public VideoTransformResult transform(VideoTransformCommand command) {
        return send(command);
    }
}
