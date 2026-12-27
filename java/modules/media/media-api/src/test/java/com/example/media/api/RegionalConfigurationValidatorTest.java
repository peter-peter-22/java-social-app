package com.example.media.api;

import com.example.media.registry.database.MediaRegionProperties;
import com.example.object_storage.regional.MinioProperties;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The one region identity of a deployment: the database/asset region, the local MinIO site and the
 * configured region list must describe the same topology.
 */
class RegionalConfigurationValidatorTest {

    @Test
    void acceptsMatchingSingleRegionAndMultiRegionConfigurations() {
        assertThatCode(() -> RegionalConfigurationValidator.validate(
                mediaRegion("test", "test", List.of("test")),
                minio("test", "test"))).doesNotThrowAnyException();

        assertThatCode(() -> RegionalConfigurationValidator.validate(
                mediaRegion("region-a", "region-a", List.of("region-a", "region-b")),
                minio("region-a", "region-a", "region-b"))).doesNotThrowAnyException();
    }

    @Test
    void rejectsADifferentMinioHomeRegion() {
        assertThatThrownBy(() -> RegionalConfigurationValidator.validate(
                mediaRegion("region-a", "region-a", List.of("region-a", "region-b")),
                minio("region-b", "region-a", "region-b")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("media.region 'region-a'")
                .hasMessageContaining("minio.home-region 'region-b'");
    }

    @Test
    void rejectsMinioRegionsThatDoNotMatchTheDatabaseRegions() {
        assertThatThrownBy(() -> RegionalConfigurationValidator.validate(
                mediaRegion("region-a", "region-a", List.of("region-a", "region-b")),
                minio("region-a", "region-a")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("media.database.regions")
                .hasMessageContaining("configured MinIO regions");
    }

    private static MediaRegionProperties mediaRegion(
            String region, String primary, List<String> regions) {
        return new MediaRegionProperties(region, new MediaRegionProperties.Database(primary, regions));
    }

    private static MinioProperties minio(String homeRegion, String... regionNames) {
        return new MinioProperties(
                homeRegion,
                new MinioProperties.ReconciliationConfiguration(false),
                new MinioProperties.StagingConfiguration("staging", 1),
                new MinioProperties.MediaConfiguration("media"),
                java.util.Arrays.stream(regionNames)
                        .map(name -> new MinioProperties.MinioRegion(
                                name, URI.create("http://minio-" + name + ":9000"),
                                "key", "secret"))
                        .toList());
    }
}
