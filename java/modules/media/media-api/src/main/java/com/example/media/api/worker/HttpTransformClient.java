package com.example.media.api.worker;

import com.example.media.contract.worker.FailureClassifier;
import com.example.media.contract.worker.RecoverableException;
import com.example.media.contract.worker.TransformCommand;
import com.example.media.contract.worker.TransformResult;
import org.jspecify.annotations.NullMarked;
import org.springframework.core.retry.RetryTemplate;
import org.springframework.http.MediaType;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

/**
 * A media worker's blocking call over HTTP: it posts the command to the worker's transform endpoint
 * and reads back the result. The messages travel in the JSON shape the contract defines.
 *
 * <p>The worker only downloads, transforms, and uploads, so the lifecycle stays in the API: the
 * complete use case turns the result into the finalize. The worker allocates fresh result asset ids
 * on every execution, so retrying the same command writes to new object keys and cannot collide
 * with a partially completed earlier attempt. The adapter retries the failures the shared
 * {@link FailureClassifier} calls recoverable: it marks its own transient vocabulary (transport
 * failures and worker server errors) as {@link RecoverableException}, so the blocking call, the
 * queued delivery, and the completion call share one retry policy. Client errors are not marked and
 * are not retried.</p>
 *
 * <p>The worker subclass adds only the media kind's path and result type.</p>
 *
 * @param <C> the command type of the media kind
 * @param <R> the result type of the media kind
 */
@NullMarked
public class HttpTransformClient<C extends TransformCommand<?>, R extends TransformResult<?>> {

    private final RestClient restClient;
    private final RetryTemplate retryTemplate;
    private final String transformPath;
    private final Class<R> resultType;

    /**
     * @param transformPath the worker endpoint, from
     *                      {@link com.example.media.contract.worker.WorkerMedia#transformPath()}
     * @param resultType    the concrete result type the response body is read as
     */
    protected HttpTransformClient(
            RestClient restClient,
            RetryTemplate retryTemplate,
            String transformPath,
            Class<R> resultType
    ) {
        this.restClient = restClient;
        this.retryTemplate = retryTemplate;
        this.transformPath = transformPath;
        this.resultType = resultType;
    }

    /** Posts the command and returns the worker's result. */
    protected R send(C command) {
        // invoke() rethrows the last failure when the retry policy is exhausted, so the caller
        // sees the marked exception itself, not a retry wrapper.
        return retryTemplate.invoke(() -> post(command));
    }

    private R post(C command) {
        try {
            var result = restClient.post()
                    .uri(transformPath)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(command)
                    .retrieve()
                    .body(resultType);
            if (result == null)
                throw new IllegalStateException(
                        "the worker returned no result for attempt " + command.job().originalAssetId().value());
            return result;
        } catch (ResourceAccessException | HttpServerErrorException e) {
            throw new RecoverableException(
                    "the worker call failed transiently for attempt " + command.job().originalAssetId().value(), e);
        }
    }
}
