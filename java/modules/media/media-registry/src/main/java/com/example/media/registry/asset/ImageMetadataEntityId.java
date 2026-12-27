package com.example.media.registry.asset;

import lombok.Getter;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.util.Objects;
import java.util.UUID;

/** The composite primary key {@code (region, asset_id)} of {@code image_metadata}. */
@Getter
@NoArgsConstructor
public final class ImageMetadataEntityId implements Serializable {
    private String region;
    private UUID assetId;

    public ImageMetadataEntityId(String region, UUID assetId) {
        this.region = region;
        this.assetId = assetId;
    }

    @Override
    public boolean equals(Object other) {
        if (!(other instanceof ImageMetadataEntityId key))
            return false;
        return Objects.equals(region, key.region) && Objects.equals(assetId, key.assetId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(region, assetId);
    }
}
