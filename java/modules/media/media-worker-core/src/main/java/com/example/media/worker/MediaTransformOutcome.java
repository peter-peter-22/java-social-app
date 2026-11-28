package com.example.media.worker;

import org.jspecify.annotations.Nullable;

import java.util.List;

/**
 * What the transform algorithm produced for one command: the outputs in the command's order and the
 * metadata of the source, when the processing could read it.
 */
public record MediaTransformOutcome<M>(List<MediaOutput<M>> outputs, @Nullable M sourceMetadata) {
    public MediaTransformOutcome {
        outputs = List.copyOf(outputs);
    }
}
