package com.example.media.registry.upload;

import com.example.media.contract.asset.AssetId;
import com.example.media.contract.transformation.TransformationVersionId;
import com.example.media.contract.upload.Upload;
import com.example.media.contract.upload.UploadId;
import com.example.media.contract.upload.UploadVisibility;
import com.example.media.registry.asset.AssetEntity;
import com.example.media.registry.transformation.TransformationVersionEntity;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.SuperBuilder;
import org.hibernate.annotations.CreationTimestamp;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.UUID;

/**
 * The {@code upload} table: the durable result of a successful upload.
 *
 * <p>The upload id is the primary key: it comes from the upload permission (or the upload start)
 * and is assigned explicitly, never generated here.</p>
 */
@Getter
@Entity
@NoArgsConstructor
@Table(name = "upload")
@SuperBuilder
public final class UploadEntity {
    @Id
    private UUID id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "asset_id", nullable = false)
    private AssetEntity asset;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private UploadVisibility visibility;
    @Column(nullable = false)
    @CreationTimestamp
    private Instant createdAt;
    /**
     * The transformation that produced the main asset, when the upload requested an incoming
     * transformation. Nullable for an uploaded original and for pre-migration uploads.
     */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "incoming_transformation_version_id")
    private @Nullable TransformationVersionEntity incomingTransformationVersion;

    public Upload toModel() {
        return new Upload(
                new UploadId(id),
                new AssetId(asset.getId()),
                visibility,
                incomingTransformationVersion == null
                        ? null
                        : new TransformationVersionId(incomingTransformationVersion.getId()),
                createdAt
        );
    }
}
