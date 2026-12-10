package com.example.media.api.upload;

import com.example.media.contract.asset.*;
import com.example.media.contract.object.ObjectLifetime;
import com.example.media.contract.object.ObjectRef;
import com.example.media.contract.port.AssetStore;
import com.example.media.contract.port.ObjectStore;
import com.example.media.contract.port.TransformationCatalog;
import com.example.media.contract.port.UploadRegistry;
import com.example.media.contract.transformation.NamedTransformation;
import com.example.media.contract.upload.*;
import com.example.media.contract.variant.NewVariant;
import com.example.media.contract.variant.VariantId;
import com.example.media.contract.worker.CompletedOutput;
import com.example.media.contract.worker.TransformResult;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;

/**
 * The complete-upload use case: finish one attempt from a worker's result or the stored original.
 *
 * <p>This is the finalize of the upload lifecycle: register the result assets in the finalizing
 * state, make the kept objects permanent, and commit one transaction where the assets become ready,
 * the upload and variant rows are inserted, and the attempt becomes successful. The result rows are
 * inserted, never reused: an asset id that is already registered is a collision and fails the
 * completion. If the finalize fails, the objects expire and the cleanup rules apply. The blocking
 * upload runs this before it responds; the async completion endpoint runs the same use case.</p>
 *
 * <p>The finalize is guarded by the status change: the ready update only accepts assets that are
 * still finalizing. The periodic cleanup treats an asset that stayed finalizing past the maximum
 * finalization duration as a failed upload and moves it to {@code DELETED}, so a result that arrives
 * after that cannot finalize it: the transaction fails and no upload row points at objects that are
 * being deleted.</p>
 *
 * <p>The plan is rebuilt from the attempt row: the transformation names recorded at start are
 * resolved again and the result outputs are matched to them in the command's order, the incoming
 * result first (when requested), then the eager results in the recorded order. The produced
 * variants pin the versions current at completion.</p>
 *
 * <p>Each result asset takes its delivery protocol from the resolved encoding of the transformation
 * that produced it (an image, an MP4 video, or an HLS playlist), and its metadata type is the
 * worker's: image metadata for an image result, video metadata for a video one.</p>
 *
 * <p>The incoming result replaces the uploaded original as the upload's main asset; the replaced
 * original is left out of the finalize so its temporary objects expire.</p>
 */
@Service
@RequiredArgsConstructor
public class CompleteMediaUpload {
    private final UploadRegistry uploadRegistry;
    private final AssetStore assetStore;
    private final TransformationCatalog transformationCatalog;
    private final ObjectStore objectStore;
    private final TransactionTemplate transactions;

    /**
     * Finalizes an original-only upload without manufacturing a worker result or metadata.
     */
    public Upload completeOriginal(AttemptId attemptId) {
        var attempt = findAttempt(attemptId);
        if (!attempt.eagerTransformationNames().isEmpty() || attempt.incomingTransformationName() != null)
            throw new IllegalArgumentException("the attempt requires transformation results: " + attemptId.value());
        return complete(attempt, List.of(), null);
    }

    private UploadAttempt findAttempt(AttemptId attemptId) {
        return uploadRegistry.findAttempt(attemptId)
                .orElseThrow(() -> new UploadNotFoundException(
                        "could not find upload attempt: " + attemptId.value()));
    }

    /**
     * Finishes the attempt and returns the finalized upload.
     *
     * @throws UploadNotFoundException  when the attempt is unknown (404)
     * @throws IllegalArgumentException when the result is for a different attempt (400)
     */
    public Upload complete(AttemptId attemptId, TransformResult<?> result) {
        var attempt = findAttempt(attemptId);
        if (!attemptId.equals(result.attemptId()))
            throw new IllegalArgumentException(
                    "the worker result is for a different attempt: " + result.attemptId().value());
        return complete(attempt, result.outputs(), result.sourceMetadata());
    }

    private Upload complete(
            UploadAttempt attempt, List<? extends CompletedOutput<?>> outputs, @Nullable Object sourceMetadata) {
        var attemptId = attempt.id();

        // Async completion may be retried. A successful attempt returns its existing upload and
        // ignores later results; a failed attempt accepts no completion at all.
        if (attempt.status() == UploadAttemptStatus.SUCCESS)
            return uploadRegistry.findUpload(attempt.key())
                    .orElseThrow(() -> new IllegalStateException(
                            "the successful attempt " + attemptId.value() + " has no upload"));
        if (attempt.status() == UploadAttemptStatus.FAILED)
            throw new IllegalStateException(
                    "the attempt " + attemptId.value() + " failed and cannot be completed");

        // The periodic cleanup deletes the registration of an upload that stayed finalizing past
        // the maximum finalization duration, which also clears the attempt's reference to its
        // original asset. Such a result can never be finalized: refuse it before any row is written.
        var originalAssetId = attempt.originalAssetId();
        if (originalAssetId == null)
            throw new IllegalStateException(
                    "the original asset of attempt " + attemptId.value() + " was cleaned up");

        var eagerNames = attempt.eagerTransformationNames();
        var incomingName = attempt.incomingTransformationName();
        var plannedCount = eagerNames.size() + (incomingName == null ? 0 : 1);
        if (outputs.size() != plannedCount)
            throw new IllegalStateException("the worker returned %d outputs for %d planned outputs of attempt %s"
                    .formatted(outputs.size(), plannedCount, attemptId.value()));

        // The plan of the command: the incoming result first, then the eager results in order. The
        // resolved transformations decide each output's delivery protocol, so the finalize does not
        // branch on the media kind.
        var incomingTransformation = incomingName == null ? null : resolveAll(List.of(incomingName)).getFirst();
        CompletedOutput<?> incomingOutput = incomingName == null ? null : outputs.getFirst();
        List<? extends CompletedOutput<?>> eagerOutputs = incomingName == null
                ? outputs
                : List.copyOf(outputs.subList(1, outputs.size()));
        var eagerTransformations = resolveAll(eagerNames);
        var plannedTransformations = new ArrayList<NamedTransformation>(plannedCount);
        if (incomingTransformation != null)
            plannedTransformations.add(incomingTransformation);
        plannedTransformations.addAll(eagerTransformations);

        var placement = objectStore.homePlacement();

        // The worker allocates fresh result asset ids on every execution. Validate them before
        // anything is registered: each id must be unique and its prefix must be the asset id
        // under the placement the command carried.
        var resultIds = new HashSet<AssetId>();
        for (var output : outputs) {
            if (!resultIds.add(output.assetId()))
                throw new IllegalStateException(
                        "the worker returned the same asset id twice for attempt " + attemptId.value());
            if (!placement.prefixOf(output.assetId()).equals(output.prefix()))
                throw new IllegalStateException(
                        "the worker returned an unexpected prefix for asset " + output.assetId().value());
        }

        // The result assets: the successful execution reports their ids and objects. The rows are
        // inserted directly in the finalizing state, because the objects under their prefixes already
        // exist. An id that is already registered is a collision and fails the completion; an
        // existing asset is never reused or modified.
        for (int i = 0; i < outputs.size(); i++)
            registerResultAsset(
                    placement,
                    outputs.get(i),
                    AssetDeliveryProtocol.of(plannedTransformations.get(i).spec()));

        if (sourceMetadata != null) {
            attachMetadata(originalAssetId, sourceMetadata);
        }

        // The kept assets: the incoming result replaces the uploaded original as the main asset.
        var mainAssetId = incomingOutput == null ? originalAssetId : incomingOutput.assetId();
        var keptIds = new ArrayList<AssetId>();
        keptIds.add(mainAssetId);
        for (var output : eagerOutputs)
            keptIds.add(output.assetId());
        var keptRefs = new ArrayList<ObjectRef>();
        if (incomingOutput == null) {
            // The uploaded original is the kept main asset; its registered objects are made
            // permanent. Fetching it also proves the row exists before anything is committed.
            var originalAsset = assetStore.findAsset(originalAssetId)
                    .orElseThrow(() -> new IllegalStateException(
                            "the original asset of attempt " + attemptId.value() + " is missing"));
            for (var object : originalAsset.objects())
                keptRefs.add(originalAsset.prefix().resolve(object));
        }
        for (var output : outputs)
            for (var object : output.objects())
                keptRefs.add(output.prefix().resolve(object));

        // The kept objects already exist under their asset prefixes; removing their expiration is
        // the existence check, so a file that expired during the upload fails here. The result
        // assets were inserted in FINALIZING and the uploaded original is in FINALIZING from its
        // registration, so the only status change left is the guarded READY update below.
        objectStore.setLifetime(keptRefs, ObjectLifetime.PERMANENT);

        return transactions.execute(_ -> {
            // The status change is the guard of the finalize: only assets that are still finalizing
            // become ready. The periodic cleanup moves a timed-out asset to DELETED, so a late result
            // fails here instead of registering an upload whose objects the cleanup is deleting.
            assetStore.setStatus(keptIds, AssetStatus.FINALIZING, AssetStatus.READY);
            var upload = uploadRegistry.registerUpload(
                    new NewUpload(
                            attempt.key(),
                            attemptId,
                            mainAssetId,
                            attempt.visibility(),
                            incomingTransformation == null
                                    ? null
                                    : incomingTransformation.currentVersionId()));
            var variants = new ArrayList<NewVariant>();
            for (int i = 0; i < eagerOutputs.size(); i++) {
                var transformation = eagerTransformations.get(i);
                variants.add(new NewVariant(
                        new VariantId(upload.id(), transformation.id()),
                        transformation.currentVersionId(),
                        eagerOutputs.get(i).assetId()));
            }
            uploadRegistry.registerVariants(variants);
            // A successful attempt leaves its consumed permission alone: the use is spent, and a
            // multi-use permission may still serve another attempt.
            uploadRegistry.finishAttempt(attemptId, AttemptOutcome.SUCCESS);
            return upload;
        });
    }

    /**
     * The recorded names of the attempt, resolved in the same order.
     */
    private List<NamedTransformation> resolveAll(List<String> names) {
        if (names.isEmpty())
            return List.of();
        var byName = new HashMap<String, NamedTransformation>();
        for (var transformation : transformationCatalog.resolveAll(names))
            byName.put(transformation.name(), transformation);
        return names.stream().map(byName::get).toList();
    }

    private static @Nullable String extensionOf(String entryPoint) {
        var dot = entryPoint.lastIndexOf('.');
        return dot < 0 ? null : entryPoint.substring(dot + 1);
    }

    /**
     * Registers one result asset in {@link AssetStatus#FINALIZING}: the worker already wrote the
     * objects under the asset's prefix, so only the make-permanent step is left. The registration is
     * an insert; an id that is already registered is a collision and fails the completion instead of
     * reusing the existing row.
     */
    private void registerResultAsset(
            AssetPlacement placement,
            CompletedOutput<?> output,
            AssetDeliveryProtocol deliveryProtocol
    ) {
        assetStore.registerAsset(new NewAsset(
                output.assetId(),
                placement,
                deliveryProtocol,
                output.contentType(),
                output.entryPoint(),
                extensionOf(output.entryPoint()),
                output.objects().size() > 1,
                output.bytes(),
                output.objects()));
        attachMetadata(output.assetId(), output.metadata());
    }

    /**
     * Attaches the worker's metadata to the asset row of its media kind. Throws when the asset is missing because of the foreign key.
     */
    private void attachMetadata(AssetId assetId, Object metadata) {
        switch (metadata) {
            case ImageMetadata image -> assetStore.setImageMetadata(assetId, image);
            case VideoMetadata video -> assetStore.setVideoMetadata(assetId, video);
            default -> throw new IllegalStateException(
                    "unknown result metadata type: " + metadata.getClass().getName());
        }
    }
}