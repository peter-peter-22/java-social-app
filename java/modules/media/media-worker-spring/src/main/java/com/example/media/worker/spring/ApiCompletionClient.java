package com.example.media.worker.spring;

import com.example.media.contract.worker.FailureClassifier;
import com.example.media.contract.worker.RecoverableException;
import com.example.media.contract.worker.TransformResult;
import org.jspecify.annotations.NullMarked;
import org.springframework.core.retry.RetryTemplate;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

/**
 * A worker's completion call back to the media API. It posts the transform result in the contract's
 * JSON shape to the completion endpoint of its media kind, which runs the same finalize use case as
 * the blocking path.
 *
 * <p>The call is retried with the shared {@link FailureClassifier} conditions: the adapter marks
 * its own transient vocabulary (transport failures and server errors) as
 * {@link RecoverableException} and retries it up to the configured limit, a 4xx answer (the attempt
 * can never accept the result) is not marked and is not retried. The message is acked only after
 * this call succeeds, so a redelivery re-runs the whole transform with fresh result asset ids.</p>
 *
 * @param <R> the result type of the media kind
 */
@NullMarked
public class ApiCompletionClient<R extends TransformResult<?>> {

    public static final String ADMIN_KEY_HEADER = "X-Admin-Key";

    private final RestClient restClient;
    private final RetryTemplate retryTemplate;
    private final String completionPath;
    private final String adminKey;

    /**
     * @param completionPath the API endpoint of this media kind, from
     *                       {@link com.example.media.contract.worker.WorkerMedia#completionPath()}
     */
    public ApiCompletionClient(
            RestClient restClient, RetryTemplate retryTemplate, String completionPath, String adminKey) {
        this.restClient = restClient;
        this.retryTemplate = retryTemplate;
        this.completionPath = completionPath;
        this.adminKey = adminKey;
    }

    /** Reports a successful transform. Throws when the API could not accept the result. */
    public void complete(R result) {
        // invoke() rethrows the last failure when the retry policy is exhausted, so the caller
        // sees the marked exception itself, not a retry wrapper.
        retryTemplate.invoke(() -> post(result));
    }

    private ResponseEntity<Void> post(R result) {
        try {
            return restClient.post()
                    .uri(completionPath)
                    .header(ADMIN_KEY_HEADER, adminKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(result)
                    .retrieve()
                    .toBodilessEntity();
        } catch (ResourceAccessException | HttpServerErrorException e) {
            throw new RecoverableException(
                    "the completion call failed transiently for upload job " + result.job().originalAssetId().value(), e);
        }
    }
}
