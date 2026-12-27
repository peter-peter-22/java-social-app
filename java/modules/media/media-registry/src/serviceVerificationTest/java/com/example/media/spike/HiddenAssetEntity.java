package com.example.media.spike;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.util.UUID;

/**
 * The hidden {@code crdb_region} shape: the id stays the only mapped identifier and the hidden
 * region column is mapped read-only. Inserts leave it to its default
 * ({@code default_to_database_primary_region(gateway_region())}).
 */
@Entity
@Table(name = "verify_asset_hidden")
public class HiddenAssetEntity {

    @Id
    @Column(name = "id", nullable = false)
    private UUID id;

    @Column(name = "home_region", nullable = false)
    private String homeRegion;

    @Column(name = "crdb_region", insertable = false, updatable = false)
    private String region;

    protected HiddenAssetEntity() {
    }

    public HiddenAssetEntity(UUID id, String homeRegion) {
        this.id = id;
        this.homeRegion = homeRegion;
    }

    public UUID getId() {
        return id;
    }

    public String getHomeRegion() {
        return homeRegion;
    }

    public String getRegion() {
        return region;
    }
}
