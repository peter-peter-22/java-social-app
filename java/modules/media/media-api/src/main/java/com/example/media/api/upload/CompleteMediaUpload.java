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
 * <p>The first insert under an upload key wins; an existing upload is returned idempotently. The
 * job context supplies the plan and permission identity. When a success webhook is enabled it is
 * called before the finalize commit: a rejected webhook is an unrecoverable upload failure and no
 * upload row is written.</p>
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
        // First write wins; a duplicate completion of the winning job is idempotent.
        var existing = uploadRegistry.findUpload(job.uploadKey());
        if (existing.isPresent())
            return existing.get();

        var originalAssetId = job.originalAssetId();
        var eagerNames = job.eagerTransformationNames();
        var incomingName = job.incomingTransformationName();
        var plannedCount = eagerNames.size() + (incomingName == null ? 0 : 1);
        if (outputs.size() != plannedCount)
            throw new IllegalStateException("the worker returned %d outputs for %d planned outputs of upload %s"
                    .formatted(outputs.size(), plannedCount, job.uploadKey().value()));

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
                        "the worker returned the same asset id twice for upload " + job.uploadKey().value());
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
                            "the original asset of upload " + job.uploadKey().value() + " is missing"));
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

        return transactions.execute(_ -> {
            assetStore.setStatus(keptIds, AssetStatus.FINALIZING, AssetStatus.READY);
            var upload = uploadRegistry.registerUpload(
                    new NewUpload(
                            job.uploadKey(),
                            mainAssetId,
                            job.visibility(),
                            incomingTransformation == null
                                    ? null
                                    : incomingTransformation.currentVersionId(),
                            job.uploadPermissionId()));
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
