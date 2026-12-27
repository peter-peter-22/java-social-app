package com.example.object_storage.regional;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.net.URI;
import java.util.List;

@ConfigurationProperties(prefix = "minio")
@Validated
public record MinioProperties(
        @NotBlank String homeRegion,
        @NotNull ReconciliationConfiguration reconciliation,
        @NotNull StagingConfiguration staging,
        @NotNull MediaConfiguration media,
        @NotEmpty List<MinioRegion> regions
) {
    public record MinioRegion(
            @NotBlank String name,
            @NotBlank URI endpoint,
            @NotBlank String accessKey,
            @NotBlank String secretKey
    ) {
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