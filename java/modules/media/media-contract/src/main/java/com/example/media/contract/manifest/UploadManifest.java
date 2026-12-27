package com.example.media.contract.manifest;

import com.example.media.contract.upload.UploadId;
import com.example.media.contract.upload.UploadVisibility;

import java.util.List;
import java.util.Objects;

/**
 * The finalized display manifest of one upload. It is the administrative read-side view a social
 * service snapshots when it attaches an upload: the original, every variant, and the upload id
 * that identifies it.
 *
 * <p>The manifest carries no object paths, placement, credentials, or asset ids.</p>
 */
public record UploadManifest(
        UploadId uploadId,
        UploadVisibility visibility,
        ManifestOriginal original,
        List<ManifestVariant> variants
) {
    public UploadManifest {
        Objects.requireNonNull(uploadId, "uploadId");
        Objects.requireNonNull(visibility, "visibility");
        Objects.requireNonNull(original, "original");
        Objects.requireNonNull(variants, "variants");
        variants = List.copyOf(variants);
    }
}
