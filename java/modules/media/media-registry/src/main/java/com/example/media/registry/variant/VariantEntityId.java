package com.example.media.registry.variant;

import lombok.Getter;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.util.Objects;
import java.util.UUID;

/**
 * Matches the composite regional primary key of the {@code variant} table:
 * {@code (region, upload_id, named_transformation_id)}.
 */
@Getter
@NoArgsConstructor
public final class VariantEntityId implements Serializable {
    private String region;
    private UUID uploadId;
    private UUID namedTransformationId;

    public VariantEntityId(String region, UUID uploadId, UUID namedTransformationId) {
        this.region = region;
        this.uploadId = uploadId;
        this.namedTransformationId = namedTransformationId;
    }

    @Override
    public boolean equals(Object other) {
        if (!(other instanceof VariantEntityId key))
            return false;
        return Objects.equals(region, key.region)
                && Objects.equals(uploadId, key.uploadId)
                && Objects.equals(namedTransformationId, key.namedTransformationId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(region, uploadId, namedTransformationId);
    }
}
