package com.example.media.contract.worker;

import com.example.media.contract.upload.AttemptId;
import org.jspecify.annotations.Nullable;

import java.util.List;

/**
 * What a worker produced for one attempt, independent of the media kind.
 * Reports metadata and the object list only: the API registers rows, changes lifetimes, and
 * finalizes the attempt.
 */
public interface TransformResult<O extends CompletedOutput<?>> {

    /** The attempt the reported outputs belong to. */
    AttemptId attemptId();

    /** The produced outputs, in the command's order. */
    List<O> outputs();

    /**
     * The metadata of the source the worker read, when it could read it. It is an {@code Object}
     * because the metadata type belongs to the media kind; the API attaches it to the original
     * asset by its type.
     */
    @Nullable Object sourceMetadata();
}
