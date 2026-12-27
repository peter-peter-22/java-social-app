package com.example.media.registry.asset;

import lombok.Getter;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.util.Objects;
import java.util.UUID;

/** The composite primary key {@code (region, asset_id)} of {@code video_metadata}. */
@Getter
@NoArgsConstructor
public final class VideoMetadataEntityId implements Serializable {
    private String region;
    private UUID assetId;

    public VideoMetadataEntityId(String region, UUID assetId) {
        this.region = region;
        this.assetId = assetId;
    }

    @Override
    public boolean equals(Object other) {
        if (!(other instanceof VideoMetadataEntityId key))
            return false;
        return Objects.equals(region, key.region) && Objects.equals(assetId, key.assetId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(region, assetId);
    }
}
