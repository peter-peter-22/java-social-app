package com.example.media.contract.worker;

import com.example.media.contract.object.ObjectRef;
import com.example.media.contract.upload.AttemptId;

import java.util.List;

/**
 * What a worker must do for one attempt, independent of the media kind.
 * Carries a source object location, the placement of the results, and the resolved operations.
 * The worker allocates a fresh asset id and prefix for every output on every execution.
 * It deliberately carries no registry entities: the worker does not know the database.
 */
public interface TransformCommand<O extends PlannedOutput<?>> {

    /** The attempt this command belongs to. Every result reports the same id. */
    AttemptId attemptId();

    /** The object the worker downloads and transforms. */
    ObjectRef source();

    /** The planned results, in the order the worker must report them. */
    List<O> outputs();
}
