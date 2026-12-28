package com.example.media.videoworker;

import com.example.media.contract.port.ObjectStore;
import com.example.media.contract.worker.VideoTransformResult;
import com.example.media.contract.worker.WorkerMedia;
import com.example.media.videoworker.transform.TransformVideo;
import com.example.media.videoworker.transform.VideoProcessing;
import com.example.media.worker.TransformMedia;
import com.example.media.worker.spring.ApiCompletionClient;
import com.example.media.worker.spring.CompletionClientFactory;
import com.example.media.worker.spring.TransformObserver;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.observation.ObservationRegistry;
import org.jspecify.annotations.NullMarked;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;

import java.time.Duration;

/**
 * The video worker's own wiring: it selects the media kind and connects the shared algorithm and
 * the shared completion adapter to the ffmpeg adapter. Everything the two workers do the same way
 * lives in {@code media-worker-core} and {@code media-worker-spring}; this class is the only place
 * that knows the worker is the video one.
 */
@Configuration
@NullMarked
public class WorkerWiringConfiguration {

    /** The wire vocabulary of the video kind: queue, paths, and the original's protocol. */
    @Bean
    WorkerMedia workerMedia() {
        return WorkerMedia.VIDEO;
    }

    /** The transform use case: the shared algorithm over the ffmpeg adapter. */
    @Bean
    TransformVideo transformVideo(
            ObjectStore objectStore,
            VideoProcessing videoProcessing,
            ObservationRegistry observations,
            MeterRegistry meters,
            @Value("${media.worker.max-concurrent-transforms:1}") int maxConcurrentTransforms,
            @Value("${media.worker.acquire-timeout-ms:30000}") long acquireTimeoutMs
    ) {
        return new TransformVideo(
                new TransformMedia(objectStore, "video-worker", maxConcurrentTransforms,
                        Duration.ofMillis(acquireTimeoutMs)),
                videoProcessing,
                new TransformObserver(observations, meters, WorkerMedia.VIDEO));
    }

    /**
     * The ffmpeg adapter: constructing it is cheap and does not touch the binaries, so a worker
     * host without them still boots its web and queue side. The adapter resolves ffmpeg and ffprobe
     * on the first transform, which then fails with the adapter's own message.
     */
    @Bean
    @Lazy
    VideoProcessing videoProcessing() {
        return new com.example.media.videoworker.transform.VideoProcessor();
    }

    /**
     * The completion call back to the API, with the shared retry policy. The read timeout is much
     * longer than the image worker's: encoding a video takes minutes.
     */
    @Bean
    ApiCompletionClient<VideoTransformResult> apiCompletionClient(
            ObservationRegistry observations,
            @Value("${media.api.base-url}") String apiBaseUrl,
            @Value("${media.api.max-retries:3}") long maxRetries,
            @Value("${media.api.retry-delay-ms:200}") long retryDelayMs,
            @Value("${media.api.connect-timeout-ms:2000}") long connectTimeoutMs,
            @Value("${media.api.read-timeout-ms:300000}") long readTimeoutMs,
            @Value("${media.api.admin-key:dev-admin-key}") String adminKey
    ) {
        return CompletionClientFactory.create(
                apiBaseUrl, WorkerMedia.VIDEO, maxRetries, retryDelayMs, connectTimeoutMs, readTimeoutMs,
                adminKey, observations);
    }
}
