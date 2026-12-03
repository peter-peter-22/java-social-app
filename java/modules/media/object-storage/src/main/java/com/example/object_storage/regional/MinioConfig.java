package com.example.object_storage.regional;

import io.minio.MinioClient;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NullMarked;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

import java.util.HashMap;
import java.util.Set;

/**
 * One shared Minio client per configured region. The clients are built eagerly and looked up by the
 * region name an {@code ObjectRef} carries.
 *
 * <p>Ownership: this configuration owns the clients for the lifetime of the application context.
 * {@code MinioClient} is {@code AutoCloseable} (it wraps an HTTP client), which is why the IDE
 * flags {@code getClient(...)} call sites with a resource warning. Callers must not close the
 * returned client: it is shared, and closing it would break every later call in this process.
 * The context closes them once via {@link #close()}.</p>
 */
@Configuration
@EnableConfigurationProperties(MinioProperties.class)
@NullMarked
@Slf4j
public class MinioConfig {
    private final HashMap<String, MinioClient> regions = new HashMap<>();

    MinioConfig(MinioProperties minioProperties) {
        for (var region : minioProperties.regions()) {
            var client = MinioClient.builder()
                    .endpoint(region.endpoint().toString())
                    .credentials(region.accessKey(), region.secretKey())
                    .build();
            regions.put(region.name(), client);
        }
    }

    /**
     * Returns the shared client of the region. The caller must not close it; see the class
     * documentation. An unknown region is a configuration error, not a null.
     */
    @SuppressWarnings("resource")
    public MinioClient getClient(String region) {
        var client = regions.get(region);
        if (client == null)
            throw new IllegalArgumentException(
                    "unknown Minio region '%s'; configured regions: %s".formatted(region, regions.keySet()));
        return client;
    }

    public Set<String> getAllRegions() {
        return Set.copyOf(regions.keySet());
    }

    /** Closes every shared client once at context shutdown. Failures are logged, not rethrown. */
    @PreDestroy
    void close() {
        for (var entry : regions.entrySet()) {
            try {
                entry.getValue().close();
            } catch (Exception e) {
                log.warn("Could not close the Minio client of region '{}'", entry.getKey(), e);
            }
        }
    }
}