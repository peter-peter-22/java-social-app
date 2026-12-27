package com.example.media.contract.worker;

import com.example.media.contract.asset.AssetId;
import com.example.media.contract.upload.UploadId;
import com.example.media.contract.upload.UploadVisibility;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Objects;

/**
 * The plan of one upload execution, carried through the worker command and echoed in the result.
 *
 * <p>The upload id is the one identity of the upload: the permission claims it, the job context
 * carries it, and the finalize inserts the upload row under it. The original asset id is the
 * execution identity: every start reserves a fresh original asset before storing the source. The
 * original-file descriptor carries the facts needed to register the original asset at
 * finalization. The worker treats this context as opaque; the API uses it on completion and
 * failure to rebuild the transform plan without database attempt rows.</p>
 */
public record UploadJobContext(
        UploadId uploadId,
        AssetId originalAssetId,
        OriginalFile originalFile,
        List<String> eagerTransformationNames,
        @Nullable String incomingTransformationName,
        UploadVisibility visibility,
        boolean webhookEnabled
) {
    public UploadJobContext {
        Objects.requireNonNull(uploadId, "uploadId");
        Objects.requireNonNull(originalAssetId, "originalAssetId");
        Objects.requireNonNull(originalFile, "originalFile");
        Objects.requireNonNull(eagerTransformationNames, "eagerTransformationNames");
        eagerTransformationNames = List.copyOf(eagerTransformationNames);
        Objects.requireNonNull(visibility, "visibility");
    }

    /** Whether this execution should report terminal outcomes to the configured webhook. */
    public boolean hasOutcomeWebhook() {
        return webhookEnabled;
    }
}