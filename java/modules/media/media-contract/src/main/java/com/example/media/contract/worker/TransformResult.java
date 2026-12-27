package com.example.media.contract.worker;

import org.jspecify.annotations.Nullable;

import java.util.List;

/**
 * What a worker produced for one upload execution, independent of the media kind.
 * Reports the job context and outputs only: the API registers rows, promotes the kept objects to
 * the media placement, and finalizes the upload.
 */
public interface TransformResult<O extends CompletedOutput<?>> {

    /** The upload job context this result belongs to. */
    UploadJobContext job();

    /** The produced outputs, in the command's order. */
    List<O> outputs();

    /**
     * The metadata of the source the worker read, when it could read it. It is an {@code Object}
     * because the metadata type belongs to the media kind; the API attaches it to the original
     * asset by its type.
     */
    @Nullable Object sourceMetadata();
}
