package com.example.media.contract.worker;

import com.example.media.contract.asset.AssetId;
import com.example.media.contract.upload.UploadKey;
import com.example.media.contract.upload.UploadPermissionId;
import com.example.media.contract.upload.UploadVisibility;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Objects;

/**
 * The plan of one upload execution, carried through the worker command and echoed in the result.
 *
 * <p>The original asset id is the execution identity: every start reserves a fresh original asset
 * before storing the source. The worker treats this context as opaque; the API uses it on
 * completion and failure to rebuild the transform plan without database attempt rows.</p>
 */
public record UploadJobContext(
        AssetId originalAssetId,
        UploadKey uploadKey,
        List<String> eagerTransformationNames,
        @Nullable String incomingTransformationName,
        UploadVisibility visibility,
        @Nullable UploadPermissionId uploadPermissionId,
        boolean webhookEnabled
) {
    public UploadJobContext {
        Objects.requireNonNull(originalAssetId, "originalAssetId");
        Objects.requireNonNull(uploadKey, "uploadKey");
        Objects.requireNonNull(eagerTransformationNames, "eagerTransformationNames");
        eagerTransformationNames = List.copyOf(eagerTransformationNames);
        Objects.requireNonNull(visibility, "visibility");
    }

    /** Whether this execution should report terminal outcomes to the configured webhook. */
    public boolean hasOutcomeWebhook() {
        return webhookEnabled && uploadPermissionId != null;
    }
}