package com.example.social.registry;

import com.example.social.contract.media.DisplayFormat;
import com.example.social.contract.media.ImageMetadata;
import com.example.social.contract.media.MediaAsset;
import com.example.social.contract.media.MediaAttachment;
import com.example.social.contract.media.MediaDeliveryProtocol;
import com.example.social.contract.media.MediaMetadata;
import com.example.social.contract.media.TransformationReference;
import com.example.social.contract.media.UploadKey;
import com.example.social.contract.media.VideoMetadata;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.SuperBuilder;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.UUID;

/** The {@code media_attachment} row: the immutable original-asset snapshot of one upload. */
@Getter
@Entity
@NoArgsConstructor
@SuperBuilder
@Table(name = "media_attachment")
public class MediaAttachmentEntity {
    @Id
    @Column(name = "upload_key", length = 100)
    private String uploadKey;
    @Column(name = "receipt_id", nullable = false, unique = true)
    private UUID receiptId;
    @Enumerated(EnumType.STRING)
    @Column(name = "display_format", nullable = false, length = 16)
    private DisplayFormat displayFormat;
    @Column(name = "original_version", nullable = false, length = 20)
    private String originalVersion;
    @Enumerated(EnumType.STRING)
    @Column(name = "original_delivery_protocol", nullable = false, length = 20)
    private MediaDeliveryProtocol originalDeliveryProtocol;
    @Column(name = "original_content_type", nullable = false, length = 127)
    private String originalContentType;
    @Column(name = "original_extension", nullable = false, length = 20)
    private String originalExtension;
    @Column(name = "original_transformation_name", length = 50)
    private @Nullable String originalTransformationName;
    @Column(name = "original_transformation_version_id")
    private @Nullable UUID originalTransformationVersionId;
    @Column(name = "original_width", nullable = false)
    private int originalWidth;
    @Column(name = "original_height", nullable = false)
    private int originalHeight;
    @Column(name = "original_duration_ms")
    private @Nullable Long originalDurationMs;

    public static MediaAttachmentEntity from(MediaAttachment attachment, UUID receiptId) {
        var asset = attachment.original();
        var metadata = asset.metadata();
        return MediaAttachmentEntity.builder()
                .uploadKey(attachment.uploadKey().value())
                .receiptId(receiptId)
                .displayFormat(attachment.displayFormat())
                .originalVersion(asset.version())
                .originalDeliveryProtocol(asset.deliveryProtocol())
                .originalContentType(asset.contentType())
                .originalExtension(asset.extension())
                .originalTransformationName(attachment.originalTransformation() == null
                        ? null
                        : attachment.originalTransformation().name())
                .originalTransformationVersionId(attachment.originalTransformation() == null
                        ? null
                        : UUID.fromString(attachment.originalTransformation().versionId()))
                .originalWidth(width(metadata))
                .originalHeight(height(metadata))
                .originalDurationMs(duration(metadata))
                .build();
    }

    public MediaAttachment toModel(List<MediaAttachmentVariantEntity> variants) {
        return new MediaAttachment(
                new UploadKey(uploadKey),
                displayFormat,
                asset(originalVersion, originalDeliveryProtocol, originalContentType, originalExtension,
                        originalWidth, originalHeight, originalDurationMs),
                originalTransformationName == null
                        ? null
                        : new TransformationReference(
                                originalTransformationName, originalTransformationVersionId.toString()),
                variants.stream().map(MediaAttachmentVariantEntity::toModel).toList());
    }

    static MediaAsset asset(
            String version,
            MediaDeliveryProtocol protocol,
            String contentType,
            String extension,
            int width,
            int height,
            @Nullable Long durationMs
    ) {
        MediaMetadata metadata = protocol.isImage()
                ? new ImageMetadata(width, height)
                : new VideoMetadata(width, height, java.util.Objects.requireNonNull(durationMs, "durationMs"));
        return new MediaAsset(version, protocol, contentType, extension, metadata);
    }

    static int width(MediaMetadata metadata) {
        return switch (metadata) {
            case ImageMetadata image -> image.width();
            case VideoMetadata video -> video.width();
        };
    }

    static int height(MediaMetadata metadata) {
        return switch (metadata) {
            case ImageMetadata image -> image.height();
            case VideoMetadata video -> video.height();
        };
    }

    static @Nullable Long duration(MediaMetadata metadata) {
        return switch (metadata) {
            case ImageMetadata ignored -> null;
            case VideoMetadata video -> video.durationMs();
        };
    }
}
