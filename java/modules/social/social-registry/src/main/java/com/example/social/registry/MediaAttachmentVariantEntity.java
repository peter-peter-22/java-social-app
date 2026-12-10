package com.example.social.registry;

import com.example.social.contract.media.MediaDeliveryProtocol;
import com.example.social.contract.media.MediaVariant;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.SuperBuilder;
import org.jspecify.annotations.Nullable;

import java.io.Serializable;
import java.util.Objects;
import java.util.UUID;

/** One {@code media_attachment_variant} row: a historical transformed rendition snapshot. */
@Getter
@Entity
@NoArgsConstructor
@SuperBuilder
@Table(name = "media_attachment_variant")
public class MediaAttachmentVariantEntity {
    @EmbeddedId
    private Id id;
    @Column(name = "transformation_version_id", nullable = false)
    private UUID transformationVersionId;
    @Column(name = "asset_version", nullable = false, length = 20)
    private String assetVersion;
    @Enumerated(EnumType.STRING)
    @Column(name = "delivery_protocol", nullable = false, length = 20)
    private MediaDeliveryProtocol deliveryProtocol;
    @Column(name = "content_type", nullable = false, length = 127)
    private String contentType;
    @Column(nullable = false, length = 20)
    private String extension;
    @Column(nullable = false)
    private int width;
    @Column(nullable = false)
    private int height;
    @Column(name = "duration_ms")
    private @Nullable Long durationMs;

    public static MediaAttachmentVariantEntity from(String uploadKey, MediaVariant variant) {
        return MediaAttachmentVariantEntity.builder()
                .id(new Id(uploadKey, variant.transformationName()))
                .transformationVersionId(UUID.fromString(variant.transformationVersionId()))
                .assetVersion(variant.asset().version())
                .deliveryProtocol(variant.asset().deliveryProtocol())
                .contentType(variant.asset().contentType())
                .extension(variant.asset().extension())
                .width(MediaAttachmentEntity.width(variant.asset().metadata()))
                .height(MediaAttachmentEntity.height(variant.asset().metadata()))
                .durationMs(MediaAttachmentEntity.duration(variant.asset().metadata()))
                .build();
    }

    public MediaVariant toModel() {
        return new MediaVariant(
                id.transformationName,
                transformationVersionId.toString(),
                MediaAttachmentEntity.asset(
                        assetVersion, deliveryProtocol, contentType, extension, width, height, durationMs));
    }

    @Getter
    @Embeddable
    @NoArgsConstructor
    @SuperBuilder
    public static class Id implements Serializable {
        @Column(name = "upload_key", length = 100)
        private String uploadKey;
        @Column(name = "transformation_name", length = 50)
        private String transformationName;

        public Id(String uploadKey, String transformationName) {
            this.uploadKey = uploadKey;
            this.transformationName = transformationName;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Id id
                    && Objects.equals(uploadKey, id.uploadKey)
                    && Objects.equals(transformationName, id.transformationName);
        }

        @Override
        public int hashCode() {
            return Objects.hash(uploadKey, transformationName);
        }
    }
}
