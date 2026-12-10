package com.example.social.contract.media;

import java.util.Objects;

/** The named transformation and pinned version that produced the original asset. */
public record TransformationReference(String name, String versionId) {
    public TransformationReference {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(versionId, "versionId");
        if (name.isBlank()) throw new IllegalArgumentException("transformation name must not be blank");
        if (versionId.isBlank()) throw new IllegalArgumentException("transformation version id must not be blank");
    }
}
