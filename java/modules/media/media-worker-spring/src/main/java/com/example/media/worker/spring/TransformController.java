package com.example.media.worker.spring;

import com.example.media.contract.worker.TransformResult;
import com.example.observability.MdcContext;
import org.jspecify.annotations.NullMarked;

import java.util.function.Function;

/**
 * The blocking entry point every worker shares. It only maps HTTP: the command becomes the use
 * case's input and the result becomes the response body, both in the JSON shape the contract
 * defines.
 *
 * <p>The worker subclass adds only the {@code @PostMapping} with its path, which comes from
 * {@link com.example.media.contract.worker.WorkerMedia#transformPath()}.</p>
 */
@NullMarked
public abstract class TransformController<C, R extends TransformResult<?>> {

    private final Function<C, R> transform;

    protected TransformController(Function<C, R> transform) {
        this.transform = transform;
    }

    /** Runs one transform command and returns the produced result. */
    public R transform(C command) {
        try (var ignored = MdcContext.with("entrypoint", "http")) {
            return transform.apply(command);
        }
    }
}
