package com.example.object_storage;

import com.example.media.contract.port.ObjectStore;
import io.micrometer.observation.ObservationRegistry;
import org.jspecify.annotations.NullMarked;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

/**
 * Wraps the Minio object store in the observation decorator. The object-store module is scanned by
 * the API and both workers; the registry is always present in the deployables, and the no-op
 * registry keeps the module's own tests working without an observability context.
 */
@Configuration
@NullMarked
public class ObservedObjectStoreConfiguration {

    @Bean
    @Primary
    ObjectStore observedObjectStore(
            MinioObjectStore delegate,
            ObjectProvider<ObservationRegistry> observations
    ) {
        return new ObservedObjectStore(
                delegate, observations.getIfAvailable(() -> ObservationRegistry.NOOP));
    }
}
