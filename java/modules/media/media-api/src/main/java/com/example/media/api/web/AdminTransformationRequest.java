package com.example.media.api.web;

import com.example.media.contract.transformation.TransformationSpec;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

/**
 * The admin body that defines or updates a named transformation. The spec travels in the shared
 * media JSON shape (the polymorphic {@code type} property of {@code media-json}), so the browser and
 * admin clients write exactly the shape the registry persists. Unknown fields are ignored, so the
 * client shape can grow without breaking this DTO.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record AdminTransformationRequest(
        @Nullable String name,
        @Schema(description = "The resolved operations; polymorphic on the `type` property "
                + "(`image` or `video`, the stored discriminator values).",
                // Sealed interface without Jackson annotations on the classpath type: name the
                // concrete shapes so orval emits a union instead of an empty object.
                oneOf = {
                        com.example.media.contract.transformation.ImageTransformationSpec.class,
                        com.example.media.contract.transformation.VideoTransformationSpec.class
                })
        @Nullable TransformationSpec spec
) {
}
