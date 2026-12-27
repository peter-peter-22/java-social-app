package com.example.social.contract.media;

import org.jspecify.annotations.Nullable;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * One attached upload: its upload id, its original asset, every variant captured at confirmation,
 * and the presentation hint. The snapshot is immutable, so historical reads keep the variant list
 * and transformation versions that existed when the attachment was confirmed.
 */
public record MediaAttachment(
        UUID uploadId,
        DisplayFormat displayFormat,
        MediaAsset original,
        @Nullable TransformationReference originalTransformation,
        List<MediaVariant> variants
) {
    public MediaAttachment {
        Objects.requireNonNull(uploadId, "uploadId");
        Objects.requireNonNull(displayFormat, "displayFormat");
        Objects.requireNonNull(original, "original");
        Objects.requireNonNull(variants, "variants");
        variants = List.copyOf(variants);
        var names = new HashSet<String>();
        for (var variant : variants) {
            Objects.requireNonNull(variant, "variant");
            if (!names.add(variant.transformationName()))
                throw new IllegalArgumentException(
                        "duplicate attachment variant: " + variant.transformationName());
        }
        if (displayFormat == DisplayFormat.IMAGE && !original.deliveryProtocol().isImage())
            throw new IllegalArgumentException("an image display format requires an image original");
        if (displayFormat != DisplayFormat.IMAGE && !original.deliveryProtocol().isVideo())
            throw new IllegalArgumentException("a video or GIF display format requires a video original");
    }
}
