package com.example.observability;

import org.slf4j.MDC;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Scoped MDC fields for the parameterized logs. The Logback OpenTelemetry appender captures the
 * configured keys, so the fields become structured attributes of the exported log records (and
 * Loki queries) without changing the message format.
 *
 * <p>The scope restores the previous values when it closes: servlet and Rabbit listener threads are
 * reused, and a leaked field would tag the next request. Use it with try-with-resources:</p>
 *
 * <pre>{@code
 * try (var ignored = MdcContext.with("upload.id", uploadId.value().toString())) {
 *     log.info("Upload started uploadId={}", uploadId.value());
 * }
 * }</pre>
 */
public final class MdcContext implements AutoCloseable {

    private final List<Runnable> restores = new ArrayList<>();

    private MdcContext() {
    }

    /** Sets one MDC field for the lifetime of the returned scope. */
    public static MdcContext with(String key, String value) {
        return with(Map.of(key, value));
    }

    /** Sets the given MDC fields for the lifetime of the returned scope. */
    public static MdcContext with(Map<String, String> fields) {
        var scope = new MdcContext();
        for (var field : fields.entrySet()) {
            var key = Objects.requireNonNull(field.getKey(), "key");
            var value = Objects.requireNonNull(field.getValue(), "value");
            var previous = MDC.get(key);
            MDC.put(key, value);
            scope.restores.add(previous == null
                    ? () -> MDC.remove(key)
                    : () -> MDC.put(key, previous));
        }
        return scope;
    }

    @Override
    public void close() {
        for (int i = restores.size() - 1; i >= 0; i--)
            restores.get(i).run();
    }
}
