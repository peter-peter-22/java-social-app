package com.example.object_storage;

import com.example.media.contract.asset.AssetPlacement;
import com.example.media.contract.object.ObjectMove;
import com.example.media.contract.object.ObjectRef;
import com.example.media.contract.port.ObjectStore;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationHandler;
import io.micrometer.observation.ObservationRegistry;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ObservedObjectStoreTest {

    private final FakeDelegate delegate = new FakeDelegate();
    private final List<Observation.Context> stopped = new ArrayList<>();
    private final ObservationRegistry registry = ObservationRegistry.create();

    ObservedObjectStoreTest() {
        registry.observationConfig().observationHandler(new ObservationHandler<>() {
            @Override
            public boolean supportsContext(Observation.Context context) {
                return true;
            }

            @Override
            public void onStop(Observation.Context context) {
                stopped.add(context);
            }
        });
    }

    @Test
    void observesEachPortOperationWithBoundedTagsAndDelegates() {
        var store = new ObservedObjectStore(delegate, registry);
        var ref = new ObjectRef("eu-west", "media", "asset/original.jpg");

        store.put(ref, new ByteArrayInputStream(new byte[]{1}), 1, "image/jpeg");
        store.get(ref);
        store.exists(ref);
        store.delete(ref);

        assertThat(delegate.calls).containsExactly("put", "get", "exists", "delete");
        assertThat(stopped).hasSize(4);
        assertThat(stopped).allSatisfy(context ->
                assertThat(context.getName()).isEqualTo("media.object_store.operation"));
        assertThat(stopped.getFirst().getLowCardinalityKeyValues())
                .anySatisfy(tag -> {
                    assertThat(tag.getKey()).isEqualTo("operation");
                    assertThat(tag.getValue()).isEqualTo("put");
                })
                .anySatisfy(tag -> {
                    assertThat(tag.getKey()).isEqualTo("bucket");
                    assertThat(tag.getValue()).isEqualTo("media");
                });
    }

    private static final class FakeDelegate implements ObjectStore {
        private final List<String> calls = new ArrayList<>();

        @Override
        public AssetPlacement homePlacement() {
            return new AssetPlacement("eu-west", "media");
        }

        @Override
        public AssetPlacement stagingPlacement() {
            return new AssetPlacement("eu-west", "staging");
        }

        @Override
        public void put(ObjectRef ref, InputStream data, long bytes, String contentType) {
            calls.add("put");
        }

        @Override
        public void put(ObjectRef ref, Path source, String contentType) {
            calls.add("put");
        }

        @Override
        public InputStream get(ObjectRef ref) {
            calls.add("get");
            return InputStream.nullInputStream();
        }

        @Override
        public void download(ObjectRef ref, Path target) {
            calls.add("download");
        }

        @Override
        public void promote(List<ObjectMove> moves) {
            calls.add("promote");
        }

        @Override
        public boolean exists(ObjectRef ref) {
            calls.add("exists");
            return true;
        }

        @Override
        public void delete(ObjectRef ref) {
            calls.add("delete");
        }
    }
}
