package com.example.media.contract.transformation;

/**
 * The resolved operations of a transformation.
 * The JSON shape is persisted in the registry (jsonb) and sent to workers; it is part of this
 * contract and must not drift. The shape is defined by the mixins in {@code media-json}: the type
 * property is "type", and the discriminator values are "image" and "video".
 */
public sealed interface TransformationSpec permits ImageTransformationSpec, VideoTransformationSpec {

    /**
     * The media type of the entry point of the output this spec produces. It is a type-level
     * derivation, not a wire property: the encodings own the value.
     */
    String contentType();
}