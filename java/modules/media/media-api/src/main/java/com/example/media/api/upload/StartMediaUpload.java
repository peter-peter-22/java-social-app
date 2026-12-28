package com.example.media.api.upload;

import com.example.media.contract.object.ObjectRef;
import com.example.media.contract.port.TransformationCatalog;
import com.example.media.contract.transformation.TransformationSpec;
import com.example.media.contract.upload.Upload;
import com.example.media.contract.upload.UploadId;
import com.example.media.contract.worker.PlannedOutput;
import com.example.media.contract.worker.TransformCommand;
import com.example.media.contract.worker.TransformResult;
import com.example.media.contract.worker.UploadJobContext;
import com.example.observability.MdcContext;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;

import java.io.InputStream;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;

/**
 * The start-upload use case for image and video: validate the request, consume a permission, write
 * the original to the staging placement, and hand the transformation to a worker. No registry row
 * is written before finalization.
 *
 * <p>Each upload execution is represented by its original asset id in an {@link UploadJobContext}.
 * The incoming transformation is mandatory for image and video uploads: its worker result replaces
 * the uploaded original, so the public media is always re-encoded and stripped of source metadata.
 * The blocking path finalizes in-process; the async path publishes the context to the worker and
 * returns immediately. Terminal failures report to the outcome webhook when configured.</p>
 */
@Slf4j
public class StartMediaUpload<
        S extends TransformationSpec,
        O extends PlannedOutput<S>,
        C extends TransformCommand<O>,
        R extends TransformResult<?>> {

    private final TransformationCatalog transformationCatalog;
    private final FailMediaUpload failMediaUpload;
    private final UploadPreparation uploadPreparation;
    private final CompleteMediaUpload completeMediaUpload;
    private final MediaPipeline<S, O, C, R> pipeline;
    private final Clock clock;
    private final MediaUploadMetrics metrics;
    private final ObservationRegistry observations;

    StartMediaUpload(
            TransformationCatalog transformationCatalog,
            FailMediaUpload failMediaUpload,
            UploadPreparation uploadPreparation,
            CompleteMediaUpload completeMediaUpload,
            MediaPipeline<S, O, C, R> pipeline,
            Clock clock,
            MediaUploadMetrics metrics,
            ObservationRegistry observations
    ) {
        this.transformationCatalog = transformationCatalog;
        this.failMediaUpload = failMediaUpload;
        this.uploadPreparation = uploadPreparation;
        this.completeMediaUpload = completeMediaUpload;
        this.pipeline = pipeline;
        this.clock = clock;
        this.metrics = metrics;
        this.observations = observations;
    }

    /** Starts the upload of one file and returns how it was accepted. */
    public StartResult start(Request request, InputStream content, long bytes, @Nullable String contentType) {
        var file = uploadPreparation.validate(request, bytes, contentType);
        pipeline.validateFile(file);
        var eagerNames = validatedEagerNames(request);
        var incomingName = validatedIncomingName(request);
        if (incomingName == null)
            throw new IllegalArgumentException(
                    "an incoming transformation is required for image and video uploads");
        if (eagerNames.contains(incomingName))
            throw new IllegalArgumentException(
                    "the incoming transformation must not be repeated as an eager transformation: " + incomingName);

        var incoming = incomingName == null ? null : resolved(incomingName);
        var eager = eagerNames.stream().map(this::resolved).toList();

        var reservation = uploadPreparation.prepare(
                request, file, content, pipeline.media().originalDeliveryProtocol(), eagerNames, incomingName);
        var uploadId = reservation.uploadId();
        var placement = reservation.stagingPlacement();
        var source = reservation.source();
        var job = new UploadJobContext(
                uploadId, reservation.originalAssetId(), reservation.originalFile(), eagerNames,
                incomingName, reservation.visibility(), reservation.webhookEnabled());

        var outputs = new ArrayList<O>();
        if (incoming != null)
            outputs.add(pipeline.plannedOutput(null, placement, incoming.spec()));
        for (var transformation : eager)
            outputs.add(pipeline.plannedOutput(transformation.name(), placement, transformation.spec()));

        var kind = pipeline.media().name().toLowerCase(Locale.ROOT);
        var async = Boolean.TRUE.equals(request.async());
        var region = placement.homeRegion();
        var mdc = new LinkedHashMap<String, String>();
        mdc.put("upload.id", uploadId.value().toString());
        mdc.put("media.kind", kind);
        mdc.put("region", region);
        if (incomingName != null)
            mdc.put("transformation.name", incomingName);
        var observation = Observation.createNotStarted("media.upload.start", observations)
                .lowCardinalityKeyValue("media.kind", kind)
                .lowCardinalityKeyValue("async", Boolean.toString(async))
                .highCardinalityKeyValue("upload.id", uploadId.value().toString())
                .highCardinalityKeyValue("region", region);
        return observation.observe(() -> {
            try (var ignored = MdcContext.with(mdc)) {
                metrics.started(kind, async);
                log.info("Upload accepted uploadId={} kind={} async={} bytes={} eager={} incoming={} region={}",
                        uploadId.value(), kind, async, bytes, eagerNames.size(), incomingName, region);
                return runJob(job, source, outputs, async);
            }
        });
    }

    private StartResult runJob(UploadJobContext job, ObjectRef source, List<O> outputs, boolean async) {
        var uploadId = job.uploadId();
        if (outputs.isEmpty()) {
            try {
                return StartResult.blocking(uploadId, completeMediaUpload.completeOriginal(job));
            } catch (RuntimeException e) {
                failUploadJob(job);
                throw e;
            }
        }

        var command = pipeline.command(job, source, outputs);
        if (async) {
            try {
                pipeline.transformAsync(command);
            } catch (RuntimeException e) {
                failUploadJob(job);
                throw e;
            }
            return StartResult.queued(uploadId, clock.instant());
        }

        R result;
        try {
            result = pipeline.transform(command);
        } catch (RuntimeException e) {
            failUploadJob(job);
            throw e;
        }
        try {
            return StartResult.blocking(uploadId, pipeline.complete(job, result));
        } catch (RuntimeException e) {
            failUploadJob(job);
            throw e;
        }
    }

    private void failUploadJob(UploadJobContext job) {
        try {
            failMediaUpload.fail(job);
        } catch (RuntimeException cleanupFailure) {
            log.warn("Could not report the upload failure for {}", job.uploadId().value(), cleanupFailure);
        }
    }

    private PlannedUpload<S> resolved(String name) {
        var transformation = transformationCatalog.resolve(name);
        return new PlannedUpload<>(transformation.name(), pipeline.requireSpec(transformation));
    }

    private static List<String> validatedEagerNames(Request request) {
        List<String> names = request.eagerTransformationNames() == null
                ? List.of()
                : request.eagerTransformationNames();
        if (names.stream().anyMatch(name -> name == null || name.isBlank()))
            throw new IllegalArgumentException("the eager transformation names must not be blank");
        if (names.size() != new HashSet<>(names).size())
            throw new IllegalArgumentException("the eager transformation names must be unique");
        return List.copyOf(names);
    }

    private static @Nullable String validatedIncomingName(Request request) {
        var name = request.incomingTransformationName();
        if (name == null)
            return null;
        if (name.isBlank())
            throw new IllegalArgumentException("the incoming transformation name must not be blank");
        return name;
    }

    private record PlannedUpload<S extends TransformationSpec>(String name, S spec) {
    }

    public record StartResult(UploadId uploadId, @Nullable Upload upload, @Nullable Instant acceptedAt) {

        static StartResult blocking(UploadId uploadId, Upload upload) {
            return new StartResult(uploadId, upload, null);
        }

        static StartResult queued(UploadId uploadId, Instant acceptedAt) {
            return new StartResult(uploadId, null, acceptedAt);
        }

        public boolean async() {
            return upload == null;
        }
    }

    public record Request(
            @Nullable String permission,
            @Nullable String extension,
            @Nullable String desiredContentType,
            @Nullable Long desiredBytes,
            @Nullable List<String> eagerTransformationNames,
            @Nullable String incomingTransformationName,
            @Nullable Boolean async
    ) {
    }
}
