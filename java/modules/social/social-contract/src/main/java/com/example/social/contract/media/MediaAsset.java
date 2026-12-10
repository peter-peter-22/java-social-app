package com.example.social.contract.media;

import java.util.Objects;

/**
 * One displayable asset of an attachment: the exact values needed to build its versioned read URL
 * and reserve its display area. The extension is required because the media read URL uses it.
 */
public record MediaAsset(
        String version,
        MediaDeliveryProtocol deliveryProtocol,
        String contentType,
        String extension,
        MediaMetadata metadata
) {
    public MediaAsset {
        Objects.requireNonNull(version, "version");
        Objects.requireNonNull(deliveryProtocol, "deliveryProtocol");
        Objects.requireNonNull(contentType, "contentType");
        Objects.requireNonNull(extension, "extension");
        Objects.requireNonNull(metadata, "metadata");
        if (deliveryProtocol.isImage() != (metadata instanceof ImageMetadata))
            throw new IllegalArgumentException(
                    "an image protocol requires image metadata and a video protocol requires video metadata");
    }
}
