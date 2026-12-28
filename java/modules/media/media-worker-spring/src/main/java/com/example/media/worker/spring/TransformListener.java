package com.example.media.worker.spring;

import com.example.media.contract.worker.TransformResult;
import com.example.observability.MdcContext;
import org.jspecify.annotations.NullMarked;

import java.util.function.Function;

/**
 * The async entry point every worker shares: it runs the same transform use case as the blocking
 * HTTP endpoint, then calls the API completion endpoint with the result. The message is acked when
 * the listener method returns, so a failure on either step throws and the container retries or
 * dead-letters the message; a redelivery re-runs the transform with fresh result asset ids.
 *
 * <p>The worker subclass adds only the {@code @RabbitListener} annotation and the queue name.</p>
 */
@NullMarked
public class TransformListener<C, R extends TransformResult<?>> {

    private final Function<C, R> transform;
    private final ApiCompletionClient<R> completionClient;

    protected TransformListener(Function<C, R> transform, ApiCompletionClient<R> completionClient) {
        this.transform = transform;
        this.completionClient = completionClient;
    }

    /** Runs the transform and reports its result; any failure propagates to the container. */
    public void onCommand(C command) {
        try (var ignored = MdcContext.with("entrypoint", "queue")) {
            var result = transform.apply(command);
            completionClient.complete(result);
        }
    }
}
