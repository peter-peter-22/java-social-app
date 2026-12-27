package com.example.object_storage.regional;

import org.junit.jupiter.api.Test;

import java.net.URI;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Region clients: one shared client per configured site and a clear failure for an unknown site. */
class MinioConfigTest {

    @Test
    void createsAClientForEveryConfiguredRegionAndRejectsAnUnknownRegion() {
        var properties = new MinioProperties(
                "region-a",
                new MinioProperties.ReconciliationConfiguration(false),
                new MinioProperties.StagingConfiguration("staging", 1),
                new MinioProperties.MediaConfiguration("media"),
                List.of(
                        region("region-a", "http://minio-a:9000", "a-key", "a-secret"),
                        region("region-b", "http://minio-b:9000", "b-key", "b-secret")));
        var config = new MinioConfig(properties);
        try {
            assertThat(config.getAllRegions()).containsExactlyInAnyOrder("region-a", "region-b");
            assertThat(config.getClient("region-a")).isNotNull();
            assertThat(config.getClient("region-b")).isSameAs(config.getClient("region-b"));
            assertThatThrownBy(() -> config.getClient("region-c"))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("unknown Minio region")
                    .hasMessageContaining("region-a")
                    .hasMessageContaining("region-b");
        } finally {
            config.close();
        }
    }

    private static MinioProperties.MinioRegion region(
            String name, String endpoint, String accessKey, String secretKey) {
        return new MinioProperties.MinioRegion(
                name, URI.create(endpoint), accessKey, secretKey);
    }
}
