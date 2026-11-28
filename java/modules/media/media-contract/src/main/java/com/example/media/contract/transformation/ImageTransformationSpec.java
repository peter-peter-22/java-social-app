package com.example.media.contract.transformation;

import org.jspecify.annotations.Nullable;

import java.util.Objects;

/**
 * The resolved operations of an image transformation.
 * Component names are the persisted JSON property names; do not rename them.
 * The shape is defined by the mixins in {@code media-json}: the type property is "type", and the
 * discriminator value is "image".
 *
 * <p>The operations are applied in this order: crop or pad to the aspect ratio, limit the
 * resolution, then encode.</p>
 */
public record ImageTransformationSpec(
        @Nullable LimitResolution limitWidth,
        @Nullable LimitResolution limitHeight,
        @Nullable AspectRatio aspectRatio,
        ImageEncoding encoding
) implements TransformationSpec {
    public ImageTransformationSpec {
        Objects.requireNonNull(encoding, "encoding");
    }

    @Override
    public String contentType() {
        return encoding.contentType();
    }
}
