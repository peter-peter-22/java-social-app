package com.example.media.api.upload;

import com.example.media.contract.asset.*;
import com.example.media.contract.object.ObjectMove;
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
import com.example.media.contract.worker.UploadJobContext;
import com.example.observability.MdcContext;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

/**
 * The complete-upload use case: finalize one upload job from a worker result or the stored original.
 *
 * <p>Nothing is registered before finalization. The finalize has two transactions separated by the
 * server-side promotion of the kept objects from the staging bucket to the media bucket:</p>
 *
 * <ol>
 *   <li>tx1 registers the kept assets (the main asset — the incoming result when requested, the
 *       original otherwise — and the eager variant results) with their metadata in the
 *       {@link AssetStatus#FINALIZING} state;</li>
 *   <li>promotion copies every kept object staging→media, proving that no staged object expired;</li>
 *   <li>tx2 inserts the upload row under the job's upload id first, moves the kept assets to
 *       {@link AssetStatus#READY}, and inserts the variant rows.</li>
 * </ol>
 *
 * <p>The finalize never pre-reads the upload row. The single global operation is the insert of the
 * upload row under the job's upload id (the primary key): the first insert wins, and a competing
 * insert fails with {@link UploadIdTakenException} and rolls the losing tx2 back. The loser
 * returns the existing upload idempotently; its tx1 assets stay {@code FINALIZING} and the periodic
 * cleanup removes them together with their promoted objects. A failed promotion leaves the tx1 rows
 * {@code FINALIZING} for the same cleanup, while the staging objects expire by the staging bucket
 * lifecycle.</p>
 *
 * <p>The success webhook is a notification sent after the finalize commit, never a publication
 * gate: a webhook rejection is logged and the committed upload stays finalized.</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CompleteMediaUpload {
    private final UploadRegistry uploadRegistry;
    private final AssetStore assetStore;
    private final TransformationCatalog transformationCatalog;
    private final ObjectStore objectStore;
    private final TransactionTemplate transactions;
    private final SocialOutcomeWebhook socialOutcomeWebhook;
    private final MediaUploadMetrics metrics;
    private final ObservationRegistry observations;

    /** Finalizes an original-only upload without manufacturing a worker result or metadata. */
    public Upload completeOriginal(UploadJobContext job) {
        if (!job.eagerTransformationNames().isEmpty() || job.incomingTransformationName() != null)
            throw new IllegalArgumentException("the upload job requires transformation results: "
                    + job.originalAssetId().value());
        return complete(job, List.of(), null);
    }

    /** Finishes the job and returns the finalized upload. */
    public Upload complete(UploadJobContext job, TransformResult<?> result) {
        // The given job context is compared with the job context the worker result.
        // In the case of a blocking transformation, this verifies if the returned job context matches what was forwarded to the worker previously.
        // The async transformation does not know the original job context and this comparison is useless.
        // TODO The job context is not excepted to ever change, this comparison might be needless complexity.
        if (!job.equals(result.job()))
            throw new IllegalArgumentException("the worker result is for a different upload job");
        return complete(job, result.outputs(), result.sourceMetadata());
    }

    private Upload complete(
            UploadJobContext job, List<? extends CompletedOutput<?>> outputs, @Nullable Object sourceMetadata) {
        var kind = MediaUploadMetrics.kindOf(job.originalFile().deliveryProtocol());
        var observation = Observation.createNotStarted("media.upload.finalize", observations)
                .lowCardinalityKeyValue("media.kind", kind)
                .highCardinalityKeyValue("upload.id", job.uploadId().value().toString());
        return observation.observe(() -> {
            try (var ignored = MdcContext.with(Map.of(
                    "upload.id", job.uploadId().value().toString(),
                    "media.kind", kind))) {
                return finalizeUpload(job, outputs, sourceMetadata, kind);
            }
        });
    }

    private Upload finalizeUpload(
            UploadJobContext job,
            List<? extends CompletedOutput<?>> outputs,
            @Nullable Object sourceMetadata,
            String kind) {
        var uploadId = job.uploadId();
        var originalAssetId = job.originalAssetId();
        var eagerNames = job.eagerTransformationNames();
        var incomingName = job.incomingTransformationName();
        var plannedCount = eagerNames.size() + (incomingName == null ? 0 : 1);
        if (outputs.size() != plannedCount)
            throw new IllegalStateException("the worker returned %d outputs for %d planned outputs of upload %s"
                    .formatted(outputs.size(), plannedCount, uploadId.value()));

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

        var stagingPlacement = objectStore.stagingPlacement();
        var homePlacement = objectStore.homePlacement();
        var region = homePlacement.homeRegion();
        var resultIds = new HashSet<AssetId>();
        for (var output : outputs) {
            if (!resultIds.add(output.assetId()))
                throw new IllegalStateException(
                        "the worker returned the same asset id twice for upload " + uploadId.value());
            if (output.assetId().equals(originalAssetId))
                throw new IllegalStateException(
                        "the worker returned the original asset id as a result for upload " + uploadId.value());
            if (!stagingPlacement.prefixOf(output.assetId()).equals(output.prefix()))
                throw new IllegalStateException(
                        "the worker returned an unexpected prefix for asset " + output.assetId().value());
        }

        var mainAssetId = incomingOutput == null ? originalAssetId : incomingOutput.assetId();
        var keptIds = new ArrayList<AssetId>();
        keptIds.add(mainAssetId);
        for (var output : eagerOutputs)
            keptIds.add(output.assetId());

        // Tx1: register the kept assets and their metadata as FINALIZING. The original is only
        // registered when it stays the main asset; an incoming result replaces it and the original
        // staging object expires by the staging lifecycle.
        transactions.executeWithoutResult(_ -> {
            if (incomingOutput == null) {
                registerOriginal(job, homePlacement);
                if (sourceMetadata != null)
                    attachMetadata(region, originalAssetId, sourceMetadata);
            }
            for (int i = 0; i < outputs.size(); i++)
                registerResultAsset(
                        region,
                        homePlacement,
                        outputs.get(i),
                        AssetDeliveryProtocol.of(plannedTransformations.get(i).spec()));
        });

        // Promotion copies the kept objects from staging to the media bucket. The copy is the
        // existence check: a missing staging object fails the finalize, and the committed tx1 rows
        // stay FINALIZING for the periodic cleanup.
        objectStore.promote(promotionMoves(job, outputs, incomingOutput == null, stagingPlacement, homePlacement));

        // Tx2: the upload row insert comes first: the upload id is its primary key, so a duplicate
        // completion loses here and the whole losing transaction rolls back. The assets become
        // READY and the variant rows are inserted in the same transaction.
        Upload upload;
        try {
            upload = transactions.execute(_ -> {
                var registered = uploadRegistry.registerUpload(
                        new NewUpload(
                                uploadId,
                                region,
                                mainAssetId,
                                job.visibility(),
                                incomingTransformation == null
                                        ? null
                                        : incomingTransformation.currentVersionId()));
                assetStore.setStatus(region, keptIds, AssetStatus.FINALIZING, AssetStatus.READY);
                var variants = new ArrayList<NewVariant>();
                for (int i = 0; i < eagerOutputs.size(); i++) {
                    var transformation = eagerTransformations.get(i);
                    variants.add(new NewVariant(
                            new VariantId(registered.id(), transformation.id()),
                            transformation.currentVersionId(),
                            eagerOutputs.get(i).assetId()));
                }
                uploadRegistry.registerVariants(region, variants);
                return registered;
            });
        } catch (UploadIdTakenException e) {
            // Another completion won the upload id: the losing tx2 rolled back and its tx1 assets
            // stay FINALIZING for the cleanup. Return the winner idempotently without notifying the
            // webhook again.
            log.info("Upload completion was a duplicate uploadId={} kind={}", uploadId.value(), kind);
            return uploadRegistry.findUpload(uploadId)
                    .orElseThrow(() -> new IllegalStateException(
                            "the upload id is taken but the upload row is missing: " + uploadId.value()));
        }

        metrics.finalized(kind);
        log.info("Upload finalized uploadId={} kind={} region={} variants={}",
                upload.id().value(), kind, region, eagerOutputs.size());

        // The success webhook is a post-commit notification, not a publication gate.
        if (job.hasOutcomeWebhook())
            notifySuccess(job);
        return upload;
    }

    private void notifySuccess(UploadJobContext job) {
        try {
            socialOutcomeWebhook.success(job, null);
        } catch (RuntimeException e) {
            log.warn("Could not deliver the social success webhook for upload {}; the upload stays "
                            + "finalized.",
                    job.uploadId().value(), e);
        }
    }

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

    private void registerOriginal(UploadJobContext job, AssetPlacement placement) {
        var originalFile = job.originalFile();
        assetStore.registerAsset(new NewAsset(
                job.originalAssetId(),
                placement,
                originalFile.deliveryProtocol(),
                originalFile.contentType(),
                originalFile.entryPoint(),
                originalFile.extension(),
                false,
                originalFile.bytes(),
                List.of(originalFile.entryPoint())));
    }

    private void registerResultAsset(
            String region,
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
        attachMetadata(region, output.assetId(), output.metadata());
    }

    private static List<ObjectMove> promotionMoves(
            UploadJobContext job,
            List<? extends CompletedOutput<?>> outputs,
            boolean keepOriginal,
            AssetPlacement stagingPlacement,
            AssetPlacement homePlacement
    ) {
        var moves = new ArrayList<ObjectMove>();
        if (keepOriginal) {
            var entryPoint = job.originalFile().entryPoint();
            moves.add(move(stagingPlacement, homePlacement, job.originalAssetId(), entryPoint));
        }
        for (var output : outputs)
            for (var object : output.objects())
                moves.add(move(stagingPlacement, homePlacement, output.assetId(), object));
        return moves;
    }

    private static ObjectMove move(
            AssetPlacement stagingPlacement,
            AssetPlacement homePlacement,
            AssetId assetId,
            String relativePath
    ) {
        ObjectRef source = stagingPlacement.prefixOf(assetId).resolve(relativePath);
        ObjectRef destination = homePlacement.prefixOf(assetId).resolve(relativePath);
        return new ObjectMove(source, destination);
    }

    private void attachMetadata(String region, AssetId assetId, Object metadata) {
        switch (metadata) {
            case ImageMetadata image -> assetStore.setImageMetadata(region, assetId, image);
            case VideoMetadata video -> assetStore.setVideoMetadata(region, assetId, video);
            default -> throw new IllegalStateException(
                    "unknown result metadata type: " + metadata.getClass().getName());
        }
    }
}
