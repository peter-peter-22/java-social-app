package com.example.media.registry.upload;

import com.example.media.contract.asset.AssetId;
import com.example.media.contract.transformation.TransformationVersionId;
import com.example.media.contract.upload.Upload;
import com.example.media.contract.upload.UploadId;
import com.example.media.contract.upload.UploadVisibility;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.SuperBuilder;
import org.hibernate.annotations.CreationTimestamp;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.UUID;

/**
 * The {@code upload} table: the durable result of a successful upload, regional by row.
 *
 * <p>The upload id is the primary key (the single global uniqueness check of a finalization): it
 * comes from the upload permission (or the upload start) and is assigned explicitly, never
 * generated here. The row's region is the accepting region; the asset is addressed by the
 * region-scoped {@code (region, asset_id)} key.</p>
 */
@Getter
@Entity
@NoArgsConstructor
@Table(name = "upload")
@SuperBuilder
public final class UploadEntity {
    @Id
    private UUID id;
    /** The row's home region (the visible CockroachDB region column). */
    @Column(name = "region", nullable = false)
    private String region;
    @Column(name = "asset_id", nullable = false)
    private UUID assetId;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private UploadVisibility visibility;
    @Column(nullable = false)
    @CreationTimestamp
    private Instant createdAt;
    /**
     * The transformation that produced the main asset, when the upload requested an incoming
     * transformation. Nullable for an uploaded original.
     */
    @Column(name = "incoming_transformation_version_id")
    private @Nullable UUID incomingTransformationVersionId;

    public Upload toModel() {
        return new Upload(
                new UploadId(id),
                region,
                new AssetId(assetId),
                visibility,
                incomingTransformationVersionId == null
                        ? null
                        : new TransformationVersionId(incomingTransformationVersionId),
                createdAt
        );
    }
}
