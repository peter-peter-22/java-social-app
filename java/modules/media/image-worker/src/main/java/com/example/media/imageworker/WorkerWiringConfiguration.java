package com.example.media.imageworker;

import com.example.media.contract.port.ObjectStore;
import com.example.media.contract.worker.WorkerMedia;
import com.example.media.imageworker.transform.ImageProcessing;
import com.example.media.imageworker.transform.TransformImage;
import com.example.media.worker.TransformMedia;
import com.example.media.worker.spring.ApiCompletionClient;
import com.example.media.worker.spring.CompletionClientFactory;
import com.example.media.worker.spring.TransformObserver;
import com.example.media.contract.worker.ImageTransformResult;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.observation.ObservationRegistry;
import org.jspecify.annotations.NullMarked;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

/**
 * The image worker's own wiring: it selects the media kind and connects the shared algorithm and
 * the shared completion adapter to the libvips adapter. Everything the two workers do the same way
 * lives in {@code media-worker-core} and {@code media-worker-spring}; this class is the only place
 * that knows the worker is the image one.
 */
@Configuration
@NullMarked
public class WorkerWiringConfiguration {

    /** The wire vocabulary of the image kind: queue, paths, and the original's protocol. */
    @Bean
    WorkerMedia workerMedia() {
        return WorkerMedia.IMAGE;
    }

    /** The transform use case: the shared algorithm over the libvips adapter. */
    @Bean
    TransformImage transformImage(
            ObjectStore objectStore,
            ImageProcessing imageProcessing,
            ObservationRegistry observations,
            MeterRegistry meters,
            @Value("${media.worker.max-concurrent-transforms:1}") int maxConcurrentTransforms,
            @Value("${media.worker.acquire-timeout-ms:30000}") long acquireTimeoutMs
    ) {
        return new TransformImage(
                new TransformMedia(objectStore, "image-worker", maxConcurrentTransforms,
                        Duration.ofMillis(acquireTimeoutMs)),
                imageProcessing,
                new TransformObserver(observations, meters, WorkerMedia.IMAGE));
    }

    /**
     * The completion call back to the API, with the shared retry policy: transport failures and
     * server errors are retried, a 4xx answer (the attempt can never accept the result) is not.
     */
    @Bean
    ApiCompletionClient<ImageTransformResult> apiCompletionClient(
            ObservationRegistry observations,
            @Value("${media.api.base-url}") String apiBaseUrl,
            @Value("${media.api.max-retries:3}") long maxRetries,
            @Value("${media.api.retry-delay-ms:200}") long retryDelayMs,
            @Value("${media.api.connect-timeout-ms:2000}") long connectTimeoutMs,
            @Value("${media.api.read-timeout-ms:30000}") long readTimeoutMs,
            @Value("${media.api.admin-key:dev-admin-key}") String adminKey
    ) {
        return CompletionClientFactory.create(
                apiBaseUrl, WorkerMedia.IMAGE, maxRetries, retryDelayMs, connectTimeoutMs, readTimeoutMs,
                adminKey, observations);
    }
}
