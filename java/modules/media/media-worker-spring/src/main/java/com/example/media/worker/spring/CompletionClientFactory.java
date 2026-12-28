package com.example.media.worker.spring;

import com.example.media.contract.worker.FailureClassifier;
import com.example.media.contract.worker.TransformResult;
import com.example.media.contract.worker.WorkerMedia;
import com.example.media.json.MediaJson;
import io.micrometer.observation.ObservationRegistry;
import org.jspecify.annotations.NullMarked;
import org.springframework.core.retry.RetryPolicy;
import org.springframework.core.retry.RetryTemplate;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;

/**
 * Builds the completion adapter every worker wires: one HTTP client, one retry policy over the
 * shared {@link FailureClassifier} conditions, and the JSON converter of the media shape. The
 * worker supplies only its API base URL, its media kind, and the timeouts.
 */
@NullMarked
public final class CompletionClientFactory {

    private CompletionClientFactory() {
    }

    /**
     * @param apiBaseUrl      the API the worker calls back, e.g. {@code http://localhost:8090}
     * @param media           the media kind, which selects the completion path
     * @param maxRetries      how many times a recoverable failure is retried
     * @param retryDelayMs    the first retry delay; it doubles up to five seconds
     * @param connectTimeoutMs the connect timeout of the HTTP client
     * @param readTimeoutMs   the read timeout; a video encode completes far later than an image one
     * @param observationRegistry the observation registry of the completion HTTP client
     */
    public static <R extends TransformResult<?>> ApiCompletionClient<R> create(
            String apiBaseUrl,
            WorkerMedia media,
            long maxRetries,
            long retryDelayMs,
            long connectTimeoutMs,
            long readTimeoutMs,
            String adminKey,
            ObservationRegistry observationRegistry
    ) {
        var httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(connectTimeoutMs))
                .build();
        var requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofMillis(readTimeoutMs));

        var retryPolicy = RetryPolicy.builder()
                .predicate(FailureClassifier::isRecoverable)
                .maxRetries(maxRetries)
                .delay(Duration.ofMillis(retryDelayMs))
                .multiplier(2)
                .maxDelay(Duration.ofSeconds(5))
                .build();

        RestClient restClient = RestClient.builder()
                .observationRegistry(observationRegistry)
                .baseUrl(apiBaseUrl)
                .requestFactory(requestFactory)
                // The result travels in the contract's JSON shape, like the worker's HTTP endpoint.
                .configureMessageConverters(converters ->
                        converters.withJsonConverter(new JacksonJsonHttpMessageConverter(MediaJson.create())))
                .build();
        return new ApiCompletionClient<>(restClient, new RetryTemplate(retryPolicy), media.completionPath(), adminKey);
    }
}
