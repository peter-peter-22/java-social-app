package com.example.media.api.read;

import com.example.media.api.security.DownloadCredential;
import com.example.media.api.security.DownloadTokenService;
import com.example.media.api.upload.UploadNotFoundException;
import com.example.media.contract.asset.Asset;
import com.example.media.contract.port.AssetStore;
import com.example.media.contract.port.ObjectStore;
import com.example.media.contract.port.UploadRegistry;
import com.example.media.contract.upload.UploadId;
import com.example.media.contract.upload.UploadVisibility;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/**
 * The read-variant use cases: deliver one named transformed result of a finalized upload, either as
 * its entry point or as one of its other objects by a path relative to the result's prefix.
 * A missing variant is a {@link VariantNotFoundException} (404).
 *
 * <p>A variant can hold more than one object. An HLS variant registers a master playlist, one
 * playlist per track, and the segments; the player resolves those paths relative to the URL of the
 * master playlist, so every object must be readable under the variant's URL path.</p>
 *
 * <p>Like the original read, a public upload is readable by anyone and a private upload requires a
 * download credential bound to this upload id and the variant asset's current version. The variant
 * is resolved first so the authorization checks the file version of the asset being read, not the
 * upload's original asset; one token still opens every object of one variant asset (an HLS player
 * needs this), while the original and each variant need their own tokens.</p>
 */
@Service
@RequiredArgsConstructor
@NullMarked
public class ReadVariant {
    private final UploadRegistry uploadRegistry;
    private final AssetStore assetStore;
    private final ObjectStore objectStore;
    private final DownloadTokenService downloadTokenService;

    /** Delivers the entry point of the named variant. */
    public StoredFile read(
            UploadId uploadId,
            String transformationName,
            @Nullable String version,
            @Nullable DownloadCredential credential
    ) {
        var variant = resolve(uploadId, transformationName, version, credential);
        return StoredFile.open(variant.asset(), objectStore, variant.visibility());
    }

    /** Delivers one registered object of the named variant by its path relative to the variant's prefix. */
    public StoredFile readFile(
            UploadId uploadId,
            String transformationName,
            @Nullable String version,
            String relativePath,
            @Nullable DownloadCredential credential
    ) {
        var variant = resolve(uploadId, transformationName, version, credential);
        return StoredFile.open(variant.asset(), relativePath, objectStore, variant.visibility());
    }

    /** Loads the variant's asset and then applies the upload's visibility and file-version rules. */
    private VariantAsset resolve(
            UploadId uploadId,
            String transformationName,
            @Nullable String version,
            @Nullable DownloadCredential credential
    ) {
        var upload = uploadRegistry.findUpload(uploadId)
                .orElseThrow(() -> new UploadNotFoundException(
                        "could not find upload with id: " + uploadId.value()));
        var variant = uploadRegistry.findVariant(upload.region(), uploadId, transformationName)
                .orElseThrow(() -> new VariantNotFoundException(
                        "could not find variant " + transformationName + " of upload " + uploadId.value()));
        var asset = assetStore.findAsset(upload.region(), variant.assetId())
                .orElseThrow(() -> new IllegalStateException(
                        "the asset of variant " + transformationName + " of upload " + uploadId.value() + " is missing"));
        downloadTokenService.authorizeVariant(upload, asset, version, credential);
        return new VariantAsset(asset, upload.visibility());
    }

    /** The resolved variant asset and the visibility that guards its reads. */
    private record VariantAsset(Asset asset, UploadVisibility visibility) {
    }
}