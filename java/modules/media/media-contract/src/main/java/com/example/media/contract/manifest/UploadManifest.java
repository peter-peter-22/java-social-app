package com.example.media.contract.manifest;

import com.example.media.contract.upload.UploadVisibility;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Objects;

/**
 * The finalized display manifest of one upload. It is the administrative read-side view a social
 * service snapshots when it attaches an upload: the original, every variant, and the upload
 * permission that produced it.
 *
 * <p>{@code uploadPermissionId} is null only for pre-permission uploads. A consumer that requires
 * proof of the exact issued permission must reject a manifest without it.</p>
 */
public record UploadManifest(
        String uploadKey,
        @Nullable String uploadPermissionId,
        UploadVisibility visibility,
        ManifestOriginal original,
        List<ManifestVariant> variants
) {
    public UploadManifest {
        Objects.requireNonNull(uploadKey, "uploadKey");
        Objects.requireNonNull(visibility, "visibility");
        Objects.requireNonNull(original, "original");
        Objects.requireNonNull(variants, "variants");
        variants = List.copyOf(variants);
    }
}
