package com.example.media.registry.asset;

import com.example.media.contract.asset.VideoMetadata;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.SuperBuilder;

import java.util.UUID;

/**
 * The {@code video_metadata} table: the recorded dimensions and duration of a video asset. Its
 * primary key is the region-scoped asset key {@code (region, asset_id)}; the composite foreign key
 * to {@code stored_asset (region, id)} cascades on asset deletion.
 */
@Getter
@Entity
@NoArgsConstructor
@SuperBuilder
@Table(name = "video_metadata")
@IdClass(VideoMetadataEntityId.class)
public final class VideoMetadataEntity {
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
    @Column(nullable = false, name = "duration_milliseconds")
    private Integer durationMilliseconds;

    public VideoMetadata toModel() {
        return new VideoMetadata(resolutionX, resolutionY, durationMilliseconds);
    }
}
