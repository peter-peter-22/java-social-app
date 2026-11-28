package com.example.media.worker;

import com.example.media.contract.transformation.TransformationSpec;

import java.nio.file.Path;

/**
 * The processing port of a worker: read the metadata of a file and apply one resolved transformation
 * to it. The production implementations are the native adapters (libvips for images, ffmpeg for
 * video); the use case tests substitute an in-memory fake.
 *
 * @param <S> the transformation spec of the media kind
 * @param <M> the metadata type of the media kind
 */
public interface MediaProcessing<S extends TransformationSpec, M> {

    /** The encoded result of one transformation: the entry file and the metadata of the media. */
    record ProcessedFile<M>(Path entryPoint, M metadata) {
    }

    /** Reads the metadata of a media file. */
    M readMetadata(Path file);

    /**
     * Applies the resolved operations to the source and writes the encoded result into the output
     * directory. The entry point must be a file inside that directory.
     */
    ProcessedFile<M> process(Path source, Path outputDir, S spec);
}
