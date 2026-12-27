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
import com.example.media.contract.worker.UploadJobContext;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;

/**
 * The complete-upload use case: finalize one upload job from a worker result or the stored original.
 *
 * <p>The finalize never pre-reads the upload row. The single global operation is the insert of the
 * upload row under the job's upload id (the primary key): the first insert wins, and a competing
 * insert fails with {@link UploadIdTakenException} and rolls the losing transaction back. The
 * loser then returns the existing upload idempotently; its result assets stay {@code FINALIZING}
 * and the periodic cleanup removes them. The job context supplies the plan, the visibility, and
 * the upload id. When a success webhook is enabled it is called before the finalize commit: a
 * rejected webhook is an unrecoverable upload failure and no upload row is written.</p>
 */
@Service
@RequiredArgsConstructor
public class CompleteMediaUpload {
    private final UploadRegistry uploadRegistry;
    private final AssetStore assetStore;
    private final TransformationCatalog transformationCatalog;
    private final ObjectStore objectStore;
    private final TransactionTemplate transactions;
    private final SocialOutcomeWebhook socialOutcomeWebhook;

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

        var placement = objectStore.homePlacement();
        var resultIds = new HashSet<AssetId>();
        for (var output : outputs) {
            if (!resultIds.add(output.assetId()))
                throw new IllegalStateException(
                        "the worker returned the same asset id twice for upload " + uploadId.value());
            if (!placement.prefixOf(output.assetId()).equals(output.prefix()))
                throw new IllegalStateException(
                        "the worker returned an unexpected prefix for asset " + output.assetId().value());
        }

        for (int i = 0; i < outputs.size(); i++)
            registerResultAsset(
                    placement,
                    outputs.get(i),
                    AssetDeliveryProtocol.of(plannedTransformations.get(i).spec()));

        if (sourceMetadata != null)
            attachMetadata(originalAssetId, sourceMetadata);

        var mainAssetId = incomingOutput == null ? originalAssetId : incomingOutput.assetId();
        var keptIds = new ArrayList<AssetId>();
        keptIds.add(mainAssetId);
        for (var output : eagerOutputs)
            keptIds.add(output.assetId());
        var keptRefs = new ArrayList<ObjectRef>();
        if (incomingOutput == null) {
            var originalAsset = assetStore.findAsset(originalAssetId)
                    .orElseThrow(() -> new IllegalStateException(
                            "the original asset of upload " + uploadId.value() + " is missing"));
            for (var object : originalAsset.objects())
                keptRefs.add(originalAsset.prefix().resolve(object));
        }
        for (var output : outputs)
            for (var object : output.objects())
                keptRefs.add(output.prefix().resolve(object));

        // Removing the expiration is the existence check, so an expired file fails here.
        objectStore.setLifetime(keptRefs, ObjectLifetime.PERMANENT);

        // The success webhook is the publication gate: a rejection or exhausted retries fails the upload.
        if (job.hasOutcomeWebhook())
            socialOutcomeWebhook.success(job, null);

        try {
            return transactions.execute(_ -> {
                // The upload row insert comes first: the upload id is its primary key, so a
                // duplicate completion loses here and the whole losing transaction rolls back.
                var upload = uploadRegistry.registerUpload(
                        new NewUpload(
                                uploadId,
                                mainAssetId,
                                job.visibility(),
                                incomingTransformation == null
                                        ? null
                                        : incomingTransformation.currentVersionId()));
                assetStore.setStatus(keptIds, AssetStatus.FINALIZING, AssetStatus.READY);
                var variants = new ArrayList<NewVariant>();
                for (int i = 0; i < eagerOutputs.size(); i++) {
                    var transformation = eagerTransformations.get(i);
                    variants.add(new NewVariant(
                            new VariantId(upload.id(), transformation.id()),
                            transformation.currentVersionId(),
                            eagerOutputs.get(i).assetId()));
                }
                uploadRegistry.registerVariants(variants);
                return upload;
            });
        } catch (UploadIdTakenException e) {
            // Another completion won the upload id: the losing rows rolled back and its assets stay
            // FINALIZING for the cleanup. Return the winner idempotently.
            return uploadRegistry.findUpload(uploadId)
                    .orElseThrow(() -> new IllegalStateException(
                            "the upload id is taken but the upload row is missing: " + uploadId.value()));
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

    private void attachMetadata(AssetId assetId, Object metadata) {
        switch (metadata) {
            case ImageMetadata image -> assetStore.setImageMetadata(assetId, image);
            case VideoMetadata video -> assetStore.setVideoMetadata(assetId, video);
            default -> throw new IllegalStateException(
                    "unknown result metadata type: " + metadata.getClass().getName());
        }
    }
}
