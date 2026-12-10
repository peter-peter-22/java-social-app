package com.example.social.contract.media;

import java.util.Objects;

/** One named transformed result of the attached upload. */
public record MediaVariant(
        String transformationName,
        String transformationVersionId,
        MediaAsset asset
) {
    public MediaVariant {
        Objects.requireNonNull(transformationName, "transformationName");
        Objects.requireNonNull(transformationVersionId, "transformationVersionId");
        Objects.requireNonNull(asset, "asset");
        if (transformationName.isBlank())
            throw new IllegalArgumentException("transformation name must not be blank");
        if (transformationVersionId.isBlank())
            throw new IllegalArgumentException("transformation version id must not be blank");
    }
}
