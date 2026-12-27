package com.example.object_storage.regional;

import jakarta.validation.Validation;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The region topology configuration: one site per region with its own endpoint and credentials,
 * the local site ({@code home-region}) must be one of them, and a single-region topology is the
 * unchanged default.
 */
class MinioPropertiesTest {
    private static final MinioProperties.ReconciliationConfiguration RECONCILIATION =
            new MinioProperties.ReconciliationConfiguration(true);
    private static final MinioProperties.StagingConfiguration STAGING =
            new MinioProperties.StagingConfiguration("staging", 1);
    private static final MinioProperties.MediaConfiguration MEDIA =
            new MinioProperties.MediaConfiguration("media");

    @Test
    void acceptsTheUnchangedSingleRegionTopology() {
        var properties = properties("test", region("test", "http://localhost:9000"));

        assertThat(properties.homeRegion()).isEqualTo("test");
        assertThat(properties.regions()).hasSize(1);
        assertThat(properties.peerRegions()).isEmpty();
        assertThat(properties.homeRegionConfiguration().name()).isEqualTo("test");
        assertThat(Validation.buildDefaultValidatorFactory().getValidator().validate(properties)).isEmpty();
    }

    @Test
    void acceptsMultipleSitesAndListsThePeersOfTheHomeRegion() {
        var properties = properties("region-a",
                region("region-a", "http://minio-a:9000"),
                region("region-b", "https://minio-b:9443"));

        assertThat(properties.peerRegions()).extracting(MinioProperties.MinioRegion::name)
                .containsExactly("region-b");
        assertThat(properties.homeRegionConfiguration().name()).isEqualTo("region-a");
        assertThat(Validation.buildDefaultValidatorFactory().getValidator().validate(properties)).isEmpty();
    }

    @Test
    void rejectsAHomeRegionThatIsNotConfigured() {
        assertThatThrownBy(() -> properties("region-c",
                region("region-a", "http://minio-a:9000"),
                region("region-b", "http://minio-b:9000")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("region-c")
                .hasMessageContaining("minio.regions");
    }

    @Test
    void rejectsDuplicateRegionNames() {
        assertThatThrownBy(() -> properties("region-a",
                region("region-a", "http://minio-a:9000"),
                region("region-a", "http://minio-b:9000")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("duplicate minio region name");
    }

    @Test
    void rejectsAnEmptyRegionList() {
        assertThatThrownBy(() -> new MinioProperties(
                "test", RECONCILIATION, STAGING, MEDIA, List.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("must not be empty");
    }

    @Test
    void rejectsEndpointsThatAreNotHttpUrls() {
        assertThatThrownBy(() -> properties("test", region("test", "ftp://minio:21")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("absolute http(s) URL");
        assertThatThrownBy(() -> properties("test", region("test", "/relative")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("absolute http(s) URL");
    }

    @Test
    void rejectsBlankPerSiteValues() {
        assertThatThrownBy(() -> properties("test", region("test", "http://minio:9000"),
                new MinioProperties.MinioRegion(" ", URI.create("http://minio-b:9000"), "key", "secret")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("name must not be blank");
        assertThatThrownBy(() -> properties("test",
                new MinioProperties.MinioRegion("test", null, "key", "secret")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("absolute http(s) URL");
        assertThatThrownBy(() -> properties("test",
                new MinioProperties.MinioRegion("test", URI.create("http://minio:9000"), "", "secret")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("access-key must not be blank");
        assertThatThrownBy(() -> properties("test",
                new MinioProperties.MinioRegion("test", URI.create("http://minio:9000"), "key", "")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("secret-key must not be blank");
        assertThatThrownBy(() -> new MinioProperties(
                " ", RECONCILIATION, STAGING, MEDIA, List.of(region("test", "http://minio:9000"))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("home-region must not be blank");
    }

    @Test
    void redactsTheSecretKeyInToString() {
        var region = new MinioProperties.MinioRegion(
                "region-a", URI.create("http://minio-a:9000"), "access", "top-secret");

        assertThat(region.toString()).contains("<redacted>");
        assertThat(region.toString()).doesNotContain("top-secret");
    }

    private static MinioProperties properties(String homeRegion, MinioProperties.MinioRegion... regions) {
        return new MinioProperties(homeRegion, RECONCILIATION, STAGING, MEDIA, Arrays.asList(regions));
    }

    private static MinioProperties.MinioRegion region(String name, String endpoint) {
        return new MinioProperties.MinioRegion(name, URI.create(endpoint), "key", "secret");
    }
}
