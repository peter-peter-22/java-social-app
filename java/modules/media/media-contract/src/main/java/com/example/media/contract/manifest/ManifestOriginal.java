package com.example.media.contract.manifest;

import org.jspecify.annotations.Nullable;

import java.util.Objects;

/**
 * The original (main) asset of an upload. The source transformation is present only when an
 * incoming transformation normalized the original; its version is pinned at finalization.
 */
public record ManifestOriginal(
        ManifestAsset asset,
        @Nullable String sourceTransformationName,
        @Nullable String sourceTransformationVersionId
) {
    public ManifestOriginal {
        Objects.requireNonNull(asset, "asset");
        if ((sourceTransformationName == null) != (sourceTransformationVersionId == null))
            throw new IllegalArgumentException(
                    "a source transformation needs both its name and its version id");
    }
}
