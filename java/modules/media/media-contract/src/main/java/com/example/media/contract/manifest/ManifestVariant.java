package com.example.media.contract.manifest;

import java.util.Objects;

/** One named transformed result of an upload, with the transformation version it pinned. */
public record ManifestVariant(
        String transformationName,
        String transformationVersionId,
        ManifestAsset asset
) {
    public ManifestVariant {
        Objects.requireNonNull(transformationName, "transformationName");
        Objects.requireNonNull(transformationVersionId, "transformationVersionId");
        Objects.requireNonNull(asset, "asset");
    }
}
