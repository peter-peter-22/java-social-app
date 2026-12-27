package com.example.object_storage.regional;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.net.URI;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;

/**
 * The MinIO topology of one media deployment: the local site ({@code homeRegion}) and every site the
 * deployment can address (the regional {@code regions} list with per-site endpoints and
 * credentials).
 *
 * <p>All sites of the media service are configured in every regional deployment: the local site is
 * the placement of this deployment's staging and media objects, while the peer entries let the
 * deployment configure and read the replicated media sites. A single-region deployment has one
 * entry; a multi-region deployment has one entry per region.</p>
 */
@ConfigurationProperties(prefix = "minio")
@Validated
public record MinioProperties(
        @NotBlank String homeRegion,
        @Valid @NotNull ReconciliationConfiguration reconciliation,
        @Valid @NotNull StagingConfiguration staging,
        @Valid @NotNull MediaConfiguration media,
        @NotEmpty List<@Valid MinioRegion> regions
) {
    public MinioProperties {
        if (homeRegion == null || homeRegion.isBlank())
            throw new IllegalArgumentException("minio.home-region must not be blank");
        if (reconciliation == null)
            throw new IllegalArgumentException("minio.reconciliation must not be null");
        if (staging == null)
            throw new IllegalArgumentException("minio.staging must not be null");
        if (staging.bucketName() == null || staging.bucketName().isBlank())
            throw new IllegalArgumentException("minio.staging.bucket-name must not be blank");
        if (staging.expirationDays() < 1)
            throw new IllegalArgumentException("minio.staging.expiration-days must be positive");
        if (media == null)
            throw new IllegalArgumentException("minio.media must not be null");
        if (media.bucketName() == null || media.bucketName().isBlank())
            throw new IllegalArgumentException("minio.media.bucket-name must not be blank");
        if (regions == null || regions.isEmpty())
            throw new IllegalArgumentException("minio.regions must not be empty");
        for (var region : regions) {
            if (region == null)
                throw new IllegalArgumentException("minio.regions must not contain null");
        }
        regions = List.copyOf(regions);

        var names = new HashSet<String>();
        for (var region : regions) {
            if (region.name() == null || region.name().isBlank())
                throw new IllegalArgumentException("minio region name must not be blank");
            if (!names.add(region.name()))
                throw new IllegalArgumentException("duplicate minio region name: '" + region.name() + "'");
            if (region.endpoint() == null || !isHttpEndpoint(region.endpoint()))
                throw new IllegalArgumentException("minio region '" + region.name()
                        + "' endpoint must be an absolute http(s) URL: " + region.endpoint());
            if (region.accessKey() == null || region.accessKey().isBlank())
                throw new IllegalArgumentException("minio region '" + region.name()
                        + "' access-key must not be blank");
            if (region.secretKey() == null || region.secretKey().isBlank())
                throw new IllegalArgumentException("minio region '" + region.name()
                        + "' secret-key must not be blank");
        }
        if (!names.contains(homeRegion))
            throw new IllegalArgumentException("minio.home-region '" + homeRegion
                    + "' must be one of minio.regions " + names);
    }

    /** The configured sites other than {@code homeRegion}: the peers of a multi-region deployment. */
    public List<MinioRegion> peerRegions() {
        return regions.stream()
                .filter(region -> !Objects.equals(region.name(), homeRegion))
                .toList();
    }

    /** The site this deployment writes to and reconciles; its name is {@code homeRegion}. */
    public MinioRegion homeRegionConfiguration() {
        return regions.stream()
                .filter(region -> Objects.equals(region.name(), homeRegion))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException(
                        "minio.home-region '" + homeRegion + "' is not configured in minio.regions"));
    }

    private static boolean isHttpEndpoint(URI endpoint) {
        var scheme = endpoint.getScheme();
        return ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme))
                && endpoint.getHost() != null && !endpoint.getHost().isBlank();
    }

    public record MinioRegion(
            @NotBlank String name,
            @NotNull URI endpoint,
            @NotBlank String accessKey,
            @NotBlank String secretKey
    ) {
        /** Redacts the secret key so configuration logging cannot leak the credential. */
        @Override
        public String toString() {
            return "MinioRegion[name=" + name
                    + ", endpoint=" + endpoint
                    + ", accessKey=" + accessKey
                    + ", secretKey=<redacted>]";
        }
    }

    public record ReconciliationConfiguration(
            @NotNull boolean enabled
    ) {
    }

    /**
     * The regional staging bucket: temporary upload and worker objects.
     *
     * @param expirationDays the max lifespan of a staged object; days are the smallest unit Minio
     *                       can set for object expiration
     */
    public record StagingConfiguration(
            @NotBlank String bucketName,
            @Min(1) int expirationDays
    ) {
    }

    /** The regional media bucket: the permanent objects of finalized assets (versioned). */
    public record MediaConfiguration(
            @NotBlank String bucketName
    ) {
    }
}
