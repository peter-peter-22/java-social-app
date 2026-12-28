package com.example.media.worker.spring;

import com.example.media.contract.worker.TransformCommand;
import com.example.media.contract.worker.WorkerBusyException;
import com.example.media.contract.worker.WorkerMedia;
import com.example.observability.MdcContext;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NullMarked;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;

/**
 * The shared observation of one worker transform: the manual {@code media.transform} span, the
 * started/completed/failed counters, the parameterized start/finish/failure log lines, and the MDC
 * fields of the transform. Both workers use it from their transform use case, so the HTTP and queue
 * entry points share one instrumentation and the worker core stays framework-free.
 *
 * <p>The upload id and source asset id are high-cardinality tags of the span only; the metric tags
 * stay bounded ({@code media.kind} and, on failure, a small reason vocabulary).</p>
 */
@Slf4j
@NullMarked
public final class TransformObserver {

    private final ObservationRegistry observations;
    private final MeterRegistry meters;
    private final String mediaKind;

    public TransformObserver(ObservationRegistry observations, MeterRegistry meters, WorkerMedia media) {
        this.observations = observations;
        this.meters = meters;
        this.mediaKind = media.name().toLowerCase(Locale.ROOT);
    }

    /** Runs one transform inside the observation, the MDC scope, the metrics, and the log lines. */
    public <R> R observe(TransformCommand<?> command, Supplier<R> transform) {
        var job = command.job();
        var uploadId = job.uploadId().value().toString();
        var outputs = command.outputs().size();
        var mdc = new LinkedHashMap<String, String>();
        mdc.put("upload.id", uploadId);
        mdc.put("media.kind", mediaKind);
        if (job.incomingTransformationName() != null)
            mdc.put("transformation.name", job.incomingTransformationName());

        var observation = Observation.createNotStarted("media.transform", observations)
                .lowCardinalityKeyValue("media.kind", mediaKind)
                .highCardinalityKeyValue("upload.id", uploadId)
                .highCardinalityKeyValue("source.asset.id", job.originalAssetId().value().toString());
        return observation.observe(() -> {
            try (var ignored = MdcContext.with(mdc)) {
                meters.counter("media.transform.started", "media.kind", mediaKind).increment();
                log.info("Transform started uploadId={} kind={} outputs={}", uploadId, mediaKind, outputs);
                try {
                    var result = transform.get();
                    meters.counter("media.transform.completed", "media.kind", mediaKind).increment();
                    log.info("Transform finished uploadId={} kind={} outputs={}", uploadId, mediaKind, outputs);
                    return result;
                } catch (RuntimeException e) {
                    meters.counter("media.transform.failed",
                            "media.kind", mediaKind, "reason", reason(e)).increment();
                    log.warn("Transform failed uploadId={} kind={} outputs={}",
                            uploadId, mediaKind, outputs, e);
                    throw e;
                }
            }
        });
    }

    /** The bounded failure vocabulary of the transform failure counter. */
    private static String reason(RuntimeException exception) {
        return switch (exception) {
            case WorkerBusyException ignored -> "busy";
            case IllegalArgumentException ignored -> "invalid";
            default -> "processing";
        };
    }
}
