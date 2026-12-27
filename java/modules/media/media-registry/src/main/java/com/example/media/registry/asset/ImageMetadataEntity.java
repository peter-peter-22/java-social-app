package com.example.media.registry.asset;

import com.example.media.contract.asset.ImageMetadata;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.SuperBuilder;

import java.util.UUID;

/**
 * The {@code image_metadata} table: the recorded dimensions of an image asset. Its primary key is
 * the region-scoped asset key {@code (region, asset_id)}; the composite foreign key to
 * {@code stored_asset (region, id)} cascades on asset deletion.
 */
@Getter
@Entity
@NoArgsConstructor
@SuperBuilder
@Table(name = "image_metadata")
@IdClass(ImageMetadataEntityId.class)
public final class ImageMetadataEntity {
    /** The row's home region (the visible CockroachDB region column). */
    @Id
    @Column(name = "region", nullable = false)
    private String region;
    @Id
    @Column(name = "asset_id", nullable = false)
    private UUID assetId;
    @Column(nullable = false, name = "resolution_x")
    private Integer resolutionX;
    @Column(nullable = false, name = "resolution_y")
    private Integer resolutionY;

    public ImageMetadata toModel() {
        return new ImageMetadata(resolutionX, resolutionY);
    }
}
