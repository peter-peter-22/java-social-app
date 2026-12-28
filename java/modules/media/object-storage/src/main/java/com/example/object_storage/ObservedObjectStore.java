package com.example.object_storage;

import com.example.media.contract.asset.AssetPlacement;
import com.example.media.contract.object.ObjectMove;
import com.example.media.contract.object.ObjectRef;
import com.example.media.contract.port.ObjectStore;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import org.jspecify.annotations.NullMarked;

import java.io.InputStream;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Decorates the {@link ObjectStore} port with one Micrometer observation per call: the Minio SDK
 * uses its own HTTP client, so its calls would otherwise only appear inside the parent use-case
 * span. The observation emits a {@code media.object_store.operation} timer and span tagged with the
 * bounded operation and bucket names; object keys and asset ids are not metric tags.
 */
@NullMarked
public class ObservedObjectStore implements ObjectStore {

    private final ObjectStore delegate;
    private final ObservationRegistry observations;

    public ObservedObjectStore(ObjectStore delegate, ObservationRegistry observations) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
        this.observations = Objects.requireNonNull(observations, "observations");
    }

    @Override
    public AssetPlacement homePlacement() {
        return delegate.homePlacement();
    }

    @Override
    public AssetPlacement stagingPlacement() {
        return delegate.stagingPlacement();
    }

    @Override
    public void put(ObjectRef ref, InputStream data, long bytes, String contentType) {
        observe("put", ref, () -> delegate.put(ref, data, bytes, contentType));
    }

    @Override
    public void put(ObjectRef ref, Path source, String contentType) {
        observe("put", ref, () -> delegate.put(ref, source, contentType));
    }

    @Override
    public InputStream get(ObjectRef ref) {
        return observe("get", ref, () -> delegate.get(ref));
    }

    @Override
    public void download(ObjectRef ref, Path target) {
        observe("download", ref, () -> delegate.download(ref, target));
    }

    @Override
    public void promote(List<ObjectMove> moves) {
        var bucket = moves.isEmpty() ? "unknown" : moves.getFirst().destination().bucket();
        observe("promote", bucket, () -> delegate.promote(moves));
    }

    @Override
    public boolean exists(ObjectRef ref) {
        return observe("exists", ref, () -> delegate.exists(ref));
    }

    @Override
    public void delete(ObjectRef ref) {
        observe("delete", ref, () -> delegate.delete(ref));
    }

    private <T> T observe(String operation, ObjectRef ref, Supplier<T> action) {
        return observe(operation, ref.bucket(), action);
    }

    private void observe(String operation, ObjectRef ref, Runnable action) {
        observe(operation, ref.bucket(), () -> {
            action.run();
            return null;
        });
    }

    private void observe(String operation, String bucket, Runnable action) {
        observe(operation, bucket, () -> {
            action.run();
            return null;
        });
    }

    private <T> T observe(String operation, String bucket, Supplier<T> action) {
        var observation = Observation.createNotStarted("media.object_store.operation", observations)
                .lowCardinalityKeyValue("operation", operation)
                .lowCardinalityKeyValue("bucket", bucket);
        return observation.observe(action);
    }
}
