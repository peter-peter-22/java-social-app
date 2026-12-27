package com.example.media.registry.asset;

import lombok.Getter;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.util.Objects;
import java.util.UUID;

/**
 * The region-scoped asset key: the composite primary key of {@code stored_asset} is
 * {@code (region, id)}. Asset ids are only unique inside a region.
 */
@Getter
@NoArgsConstructor
public final class AssetEntityId implements Serializable {
    private String region;
    private UUID id;

    public AssetEntityId(String region, UUID id) {
        this.region = region;
        this.id = id;
    }

    @Override
    public boolean equals(Object other) {
        if (!(other instanceof AssetEntityId key))
            return false;
        return Objects.equals(region, key.region) && Objects.equals(id, key.id);
    }

    @Override
    public int hashCode() {
        return Objects.hash(region, id);
    }
}
