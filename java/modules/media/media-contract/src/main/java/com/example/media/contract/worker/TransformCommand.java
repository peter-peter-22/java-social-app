package com.example.media.contract.worker;

import com.example.media.contract.object.ObjectRef;

import java.util.List;

/**
 * What a worker must do for one upload execution, independent of the media kind.
 * Carries the upload job context, a source object location, and the resolved operations.
 * The worker allocates a fresh asset id and prefix for every output on every execution.
 * It deliberately carries no registry entities: the worker does not know the database.
 */
public interface TransformCommand<O extends PlannedOutput<?>> {

    /** The upload job context of this execution. Every result echoes the same context. */
    UploadJobContext job();

    /** The object the worker downloads and transforms. */
    ObjectRef source();

    /** The planned results, in the order the worker must report them. */
    List<O> outputs();
}
