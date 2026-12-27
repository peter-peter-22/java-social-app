package com.example.media.spike;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;

import java.io.Serializable;
import java.util.Objects;
import java.util.UUID;

/**
 * The visible custom region column shape: {@code region crdb_internal_region} is the first half of
 * the composite primary key and is mapped as a plain {@code String}.
 */
@Entity
@Table(name = "verify_asset")
@IdClass(VisibleAssetEntity.Key.class)
public class VisibleAssetEntity {

    @Id
    @Column(name = "region", nullable = false)
    private String region;

    @Id
    @Column(name = "id", nullable = false)
    private UUID id;

    @Column(name = "home_region", nullable = false)
    private String homeRegion;

    protected VisibleAssetEntity() {
    }

    public VisibleAssetEntity(String region, UUID id, String homeRegion) {
        this.region = region;
        this.id = id;
        this.homeRegion = homeRegion;
    }

    public String getRegion() {
        return region;
    }

    public UUID getId() {
        return id;
    }

    public String getHomeRegion() {
        return homeRegion;
    }

    public void setHomeRegion(String homeRegion) {
        this.homeRegion = homeRegion;
    }

    public static class Key implements Serializable {

        private String region;
        private UUID id;

        protected Key() {
        }

        public Key(String region, UUID id) {
            this.region = region;
            this.id = id;
        }

        @Override
        public boolean equals(Object other) {
            if (!(other instanceof Key key)) {
                return false;
            }
            return Objects.equals(region, key.region) && Objects.equals(id, key.id);
        }

        @Override
        public int hashCode() {
            return Objects.hash(region, id);
        }
    }
}
