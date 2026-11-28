package com.example.media.api.upload;

import com.example.media.api.security.UploadPermissionValidator;
import com.example.media.contract.asset.AssetId;
import com.example.media.contract.asset.NewAsset;
import com.example.media.contract.object.ObjectLifetime;
import com.example.media.contract.object.ObjectRef;
import com.example.media.contract.port.AssetStore;
import com.example.media.contract.port.ObjectStore;
import com.example.media.contract.port.TransformationCatalog;
import com.example.media.contract.port.UploadRegistry;
import com.example.media.contract.transformation.TransformationSpec;
import com.example.media.contract.upload.AttemptId;
import com.example.media.contract.upload.NewUploadAttempt;
import com.example.media.contract.upload.Upload;
import com.example.media.contract.upload.UploadKey;
import com.example.media.contract.upload.UploadVisibility;
import com.example.media.contract.worker.PlannedOutput;
import com.example.media.contract.worker.TransformCommand;
import com.example.media.contract.worker.TransformResult;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.InputStream;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

/**
 * The start-upload use case for every media kind: validate the request, start an attempt, write the
 * original to the object store, and hand the transformation to a worker.
 *
 * <p>The blocking worker adapter retries recoverable failures. Each worker execution allocates fresh
 * result asset ids, so a retry writes to new object keys. If the worker finally fails, the attempt
 * is marked {@code FAILED}; the temporary objects of the failed executions expire.</p>
 *
 * <p>The async adapter publishes the same command and returns immediately. The attempt stays
 * {@code PENDING} until the worker calls the completion endpoint, which finalizes it; a dead-letter
 * marks it {@code FAILED}. The result of an async start is a queued upload, not a finalized one.</p>
 *
 * <p>The order of the command's outputs is the wire contract with the worker: the incoming result
 * first (when requested), then the eager results in request order. The worker reports its results
 * in the same order, and {@link CompleteMediaUpload} rebuilds the plan from the attempt row the same
 * way.</p>
 *
 * <p>The upload presents an {@link UploadPermissionValidator permission}: its stored constraints
 * must match the request, one use of it is reserved in the attempt's transaction, and it names the
 * upload key and visibility. A request that fails the check is denied before anything is written; a
 * request that passes but fails later spends the use, which bounds abuse. Without a permission the
 * upload is public, and it is only accepted while the deployment does not require one.</p>
 *
 * <p>A rejection is an {@link IllegalArgumentException} (or a
 * {@link com.example.media.contract.transformation.TransformationNotFoundException}) and is
 * delivered as 400; a denied permission is an
 * {@link com.example.media.contract.upload.UploadPermissionDeniedException} and is delivered as
 * 403; anything else is an unexpected failure. The only media-kind-specific behavior lives in the
 * {@link MediaPipeline} the subclass supplies.</p>
 *
 * @param <S> the transformation spec of the media kind
 * @param <O> the planned output of the media kind
 * @param <C> the worker command of the media kind
 * @param <R> the worker result of the media kind
 */
@Slf4j
public class StartMediaUpload<
        S extends TransformationSpec,
        O extends PlannedOutput<S>,
        C extends TransformCommand<O>,
        R extends TransformResult<?>> {

    private static final String DEFAULT_CONTENT_TYPE = "application/octet-stream";

    private final UploadRegistry uploadRegistry;
    private final AssetStore assetStore;
    private final TransformationCatalog transformationCatalog;
    private final ObjectStore objectStore;
    private final CompleteMediaUpload completeMediaUpload;
    private final FailImageUpload failImageUpload;
    private final UploadPermissionValidator uploadPermissionValidator;
    private final TransactionTemplate transactions;
    private final MediaPipeline<S, O, C, R> pipeline;

    public StartMediaUpload(
            UploadRegistry uploadRegistry,
            AssetStore assetStore,
            TransformationCatalog transformationCatalog,
            ObjectStore objectStore,
            CompleteMediaUpload completeMediaUpload,
            FailImageUpload failImageUpload,
            UploadPermissionValidator uploadPermissionValidator,
            TransactionTemplate transactions,
            MediaPipeline<S, O, C, R> pipeline
    ) {
        this.uploadRegistry = uploadRegistry;
        this.assetStore = assetStore;
        this.transformationCatalog = transformationCatalog;
        this.objectStore = objectStore;
        this.completeMediaUpload = completeMediaUpload;
        this.failImageUpload = failImageUpload;
        this.uploadPermissionValidator = uploadPermissionValidator;
        this.transactions = transactions;
        this.pipeline = pipeline;
    }

    /**
     * Starts the upload of one file and returns how it was accepted.
     *
     * @param request     the client's request, validated here
     * @param content     the uploaded file
     * @param bytes       the size of the uploaded file
     * @param contentType the content type the client sent the file with, if any
     */
    public StartResult start(Request request, InputStream content, long bytes, @Nullable String contentType) {
        // A present key is validated before anything else: a permission may supply it, but a
        // malformed one is a 400 either way.
        var requestedKey = requestedKey(request);
        var extension = validatedExtension(request);
        var eagerNames = validatedEagerNames(request);
        var incomingName = validatedIncomingName(request);
        if (incomingName != null && eagerNames.contains(incomingName))
            throw new IllegalArgumentException(
                    "the incoming transformation must not be repeated as an eager transformation: " + incomingName);
        if (bytes <= 0)
            throw new IllegalArgumentException("the uploaded file is empty");
        if (request.desiredBytes() != null && request.desiredBytes() != bytes)
            throw new IllegalArgumentException("the file size does not match the expected value");
        var resolvedContentType = contentType == null ? DEFAULT_CONTENT_TYPE : contentType;
        if (request.desiredContentType() != null && !request.desiredContentType().equals(resolvedContentType))
            throw new IllegalArgumentException("the file content type does not match the expected value");

        // Resolving is part of the validation: an unknown name or a spec of the other media kind
        // rejects the request before any row or object is written.
        var incoming = incomingName == null ? null : resolved(incomingName);
        var eager = eagerNames.stream().map(this::resolved).toList();

        var placement = objectStore.homePlacement();
        var originalId = AssetId.generate();
        var entryPoint = "original." + extension;

        // One transaction keeps the permission reservation and the process lock together with the
        // attempt registration: a rejected request spends no use, and a request that rolls back
        // takes its reservation with it.
        var reservation = transactions.execute(status -> {
            var permission = uploadPermissionValidator.consume(
                    request.permission(),
                    new UploadPermissionValidator.Constraints(
                            request.uploadKey(), extension, resolvedContentType, bytes, eagerNames, incomingName));
            var key = permission == null ? requiredKey(requestedKey) : permission.uploadKey();
            var visibility = permission == null ? UploadVisibility.PUBLIC : permission.visibility();
            uploadRegistry.openOrGetProcess(key);
            assetStore.registerAsset(new NewAsset(
                    originalId,
                    placement,
                    pipeline.media().originalDeliveryProtocol(),
                    resolvedContentType,
                    entryPoint,
                    extension,
                    false,
                    bytes,
                    List.of(entryPoint)));
            var id = uploadRegistry.createAttempt(new NewUploadAttempt(
                    key,
                    originalId,
                    eagerNames,
                    incomingName,
                    visibility,
                    permission == null ? null : permission.id()));
            uploadRegistry.activateAttempt(key, id);
            return new Reservation(key, id);
        });
        var key = reservation.key();
        var attemptId = reservation.attemptId();

        // The original starts temporary: an upload that never finalizes expires on its own.
        var source = placement.prefixOf(originalId).resolve(entryPoint);
        objectStore.put(source, content, bytes, resolvedContentType, ObjectLifetime.TEMPORARY);

        var outputs = new ArrayList<O>();
        if (incoming != null)
            outputs.add(pipeline.plannedOutput(null, placement, incoming.spec()));
        for (var transformation : eager)
            outputs.add(pipeline.plannedOutput(transformation.name(), placement, transformation.spec()));

        // A request without any transformation keeps the uploaded original as-is.
        if (outputs.isEmpty())
            return StartResult.blocking(
                    key, pipeline.complete(attemptId, pipeline.emptyResult(attemptId)));

        var command = pipeline.command(attemptId, source, outputs);
        if (Boolean.TRUE.equals(request.async())) {
            try {
                pipeline.transformAsync(command);
            } catch (RuntimeException e) {
                failAttempt(attemptId);
                throw e;
            }
            // The attempt stays PENDING; the completion endpoint finalizes it when the worker calls
            // back. The acceptance time is reported so the client knows when the upload was taken.
            var attempt = uploadRegistry.findAttempt(attemptId)
                    .orElseThrow(() -> new IllegalStateException(
                            "the attempt " + attemptId.value() + " is missing"));
            return StartResult.queued(key, attempt.createdAt());
        }

        R result;
        try {
            result = pipeline.transform(command);
        } catch (RuntimeException e) {
            failAttempt(attemptId);
            throw e;
        }
        return StartResult.blocking(key, pipeline.complete(attemptId, result));
    }

    /**
     * Marks the attempt failed when the worker finally gave up. The blocking adapter retries the
     * recoverable failures internally; the objects of its failed executions stay temporary and
     * expire because their asset identities were never registered.
     */
    private void failAttempt(AttemptId attemptId) {
        try {
            failImageUpload.fail(attemptId);
        } catch (RuntimeException cleanupFailure) {
            // Keep the original worker failure as the primary error.
            log.warn("Could not mark upload attempt {} as failed", attemptId.value(), cleanupFailure);
        }
    }

    /** Resolves the named transformation and checks that it belongs to this media kind. */
    private PlannedUpload<S> resolved(String name) {
        var transformation = transformationCatalog.resolve(name);
        return new PlannedUpload<>(transformation.name(), pipeline.requireSpec(transformation));
    }

    private static @Nullable UploadKey requestedKey(Request request) {
        if (request.uploadKey() == null)
            return null;
        return new UploadKey(request.uploadKey());
    }

    private static UploadKey requiredKey(@Nullable UploadKey requestedKey) {
        if (requestedKey == null)
            throw new IllegalArgumentException("the upload key is required");
        return requestedKey;
    }

    private static String validatedExtension(Request request) {
        if (request.extension() == null || request.extension().isBlank())
            throw new IllegalArgumentException("the extension of the upload is required");
        return request.extension();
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

    /** The resolved transformation name and typed spec of one planned output. */
    private record PlannedUpload<S extends TransformationSpec>(String name, S spec) {
    }

    /** The resolved identity of the started upload: the key the permission or the client chose. */
    private record Reservation(UploadKey key, AttemptId attemptId) {
    }

    /**
     * How an upload was accepted: a finalized upload, or a queued upload whose eager and incoming
     * transformations still run.
     */
    public record StartResult(UploadKey key, @Nullable Upload upload, @Nullable Instant acceptedAt) {

        static StartResult blocking(UploadKey key, Upload upload) {
            return new StartResult(key, upload, null);
        }

        static StartResult queued(UploadKey key, Instant acceptedAt) {
            return new StartResult(key, null, acceptedAt);
        }

        /** Whether the transformations run on the queue; the upload does not exist yet. */
        public boolean async() {
            return upload == null;
        }
    }

    /** The client's upload request as this use case takes it. Nulls and mismatches are 400s. */
    public record Request(
            @Nullable String permission,
            @Nullable String uploadKey,
            @Nullable String extension,
            @Nullable String desiredContentType,
            @Nullable Long desiredBytes,
            @Nullable List<String> eagerTransformationNames,
            @Nullable String incomingTransformationName,
            @Nullable Boolean async
    ) {
    }
}
