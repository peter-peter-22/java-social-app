package com.example.media.registry.variant;

import com.example.media.contract.asset.AssetId;
import com.example.media.contract.transformation.NamedTransformationId;
import com.example.media.contract.transformation.TransformationVersionId;
import com.example.media.contract.upload.UploadId;
import com.example.media.contract.variant.Variant;
import com.example.media.contract.variant.VariantId;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.SuperBuilder;
import org.hibernate.annotations.CreationTimestamp;

import java.time.Instant;
import java.util.UUID;

/**
 * The {@code variant} table: a named transformed result of an upload, regional by row. Its
 * primary key is {@code (region, upload_id, named_transformation_id)}; the asset is addressed by
 * the region-scoped {@code (region, asset_id)} key. The named transformation and version are
 * global reference rows referenced by their ids.
 */
@Getter
@Entity
@NoArgsConstructor
@SuperBuilder
@Table(name = "variant")
@IdClass(VariantEntityId.class)
public final class VariantEntity {
    /** The row's home region (the visible CockroachDB region column). */
    @Id
    @Column(name = "region", nullable = false)
    private String region;
    @Id
    @Column(name = "upload_id", nullable = false)
    private UUID uploadId;
    @Id
    @Column(name = "named_transformation_id", nullable = false)
    private UUID namedTransformationId;
    @Column(name = "transformation_version_id", nullable = false)
    private UUID transformationVersionId;
    @Column(nullable = false)
    @CreationTimestamp
    private Instant createdAt;
    @Column(name = "asset_id", nullable = false)
    private UUID assetId;

    public Variant toModel() {
        return new Variant(
                new VariantId(
                        new UploadId(uploadId),
                        new NamedTransformationId(namedTransformationId)),
                new TransformationVersionId(transformationVersionId),
                new AssetId(assetId),
                createdAt
        );
    }
}
