package com.example.media.api;

import com.example.media.registry.database.MediaRegionProperties;
import com.example.object_storage.regional.MinioProperties;
import org.jspecify.annotations.NullMarked;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * Verifies that a media deployment has one consistent region identity before it starts serving:
 * {@code media.region} (CockroachDB locality, gateway assertion, asset/upload placement) must be
 * the local MinIO site ({@code minio.home-region}), and the database region list
 * ({@code media.database.regions}) must name exactly the configured MinIO sites
 * ({@code minio.regions}).
 *
 * <p>The validator is a normal component: constructor validation fails application startup on a
 * mismatch instead of letting a deployment write rows and objects to different regions.</p>
 */
@Component
@NullMarked
public class RegionalConfigurationValidator {
    public RegionalConfigurationValidator(MediaRegionProperties mediaRegion, MinioProperties minio) {
        validate(mediaRegion, minio);
    }

    public static void validate(MediaRegionProperties mediaRegion, MinioProperties minio) {
        var deploymentRegion = mediaRegion.region();
        if (!deploymentRegion.equals(minio.homeRegion()))
            throw new IllegalStateException("media.region '" + deploymentRegion
                    + "' must match minio.home-region '" + minio.homeRegion()
                    + "' for a consistent regional deployment");

        var databaseRegions = new TreeSet<>(mediaRegion.database().regions());
        var minioRegions = minio.regions().stream()
                .map(MinioProperties.MinioRegion::name)
                .collect(Collectors.toCollection(TreeSet::new));
        if (!databaseRegions.equals(minioRegions))
            throw new IllegalStateException("media.database.regions " + List.copyOf(databaseRegions)
                    + " must match the configured MinIO regions " + List.copyOf(minioRegions));
    }
}
