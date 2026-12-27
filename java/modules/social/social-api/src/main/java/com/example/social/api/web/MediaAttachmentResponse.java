package com.example.social.api.web;

import com.example.social.contract.media.ImageMetadata;
import com.example.social.contract.media.MediaAsset;
import com.example.social.contract.media.MediaAttachment;
import com.example.social.contract.media.MediaMetadata;
import com.example.social.contract.media.MediaVariant;
import com.example.social.contract.media.TransformationReference;
import com.example.social.contract.media.VideoMetadata;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.UUID;

/** The reusable display view of one attached upload. */
public record MediaAttachmentResponse(
        UUID uploadId,
        String displayFormat,
        OriginalMediaResponse original,
        List<MediaVariantResponse> variants
) {
    public MediaAttachmentResponse {
        variants = List.copyOf(variants);
    }

    public static MediaAttachmentResponse of(MediaAttachment attachment) {
        return new MediaAttachmentResponse(
                attachment.uploadId(),
                attachment.displayFormat().name(),
                new OriginalMediaResponse(
                        MediaAssetResponse.of(attachment.original()),
                        TransformationResponse.of(attachment.originalTransformation())),
                attachment.variants().stream().map(MediaVariantResponse::of).toList());
    }

    public record OriginalMediaResponse(
            MediaAssetResponse asset,
            @Nullable TransformationResponse sourceTransformation
    ) {
    }

    public record TransformationResponse(String name, String versionId) {
        static @Nullable TransformationResponse of(@Nullable TransformationReference reference) {
            return reference == null
                    ? null
                    : new TransformationResponse(reference.name(), reference.versionId());
        }
    }

    public record MediaVariantResponse(
            String transformationName,
            String transformationVersionId,
            MediaAssetResponse asset
    ) {
        static MediaVariantResponse of(MediaVariant variant) {
            return new MediaVariantResponse(
                    variant.transformationName(),
                    variant.transformationVersionId(),
                    MediaAssetResponse.of(variant.asset()));
        }
    }

    public record MediaAssetResponse(
            String version,
            String deliveryProtocol,
            String contentType,
            String extension,
            MediaMetadataResponse metadata
    ) {
        static MediaAssetResponse of(MediaAsset asset) {
            return new MediaAssetResponse(
                    asset.version(),
                    asset.deliveryProtocol().name(),
                    asset.contentType(),
                    asset.extension(),
                    MediaMetadataResponse.of(asset.metadata()));
        }
    }

    public record MediaMetadataResponse(String kind, int width, int height, @Nullable Long durationMs) {
        static MediaMetadataResponse of(MediaMetadata metadata) {
            return switch (metadata) {
                case ImageMetadata image ->
                        new MediaMetadataResponse("IMAGE", image.width(), image.height(), null);
                case VideoMetadata video ->
                        new MediaMetadataResponse(
                                "VIDEO", video.width(), video.height(), video.durationMs());
            };
        }
    }
}
