package com.example.object_storage.reconciliation.changelist.buckets;

import com.example.object_storage.reconciliation.MinioReconciliation;
import com.example.object_storage.regional.MinioProperties;
import io.minio.MinioClient;
import io.minio.SetBucketVersioningArgs;
import io.minio.messages.VersioningConfiguration;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * The regional media bucket: the permanent objects of finalized assets. It is versioned so
 * promotion writes a new version and the per-bucket replication to every peer site (configured by
 * the deployment bootstrap {@code configure-minio-replication.bash}) replicates versions and
 * delete markers.
 */
@Component
@RequiredArgsConstructor
@EnableConfigurationProperties(MinioProperties.class)
class Media extends MinioReconciliation {
    private final MinioProperties minioProperties;

    @Override
    public String getName() {
        return "Create the media bucket";
    }

    @Override
    public void apply(MinioClient client) {
        var bucketName = minioProperties.media().bucketName();

        // The bucket is private by default.
        createBucketIfNotExists(client, bucketName);

        try {
            client.setBucketVersioning(SetBucketVersioningArgs.builder()
                    .bucket(bucketName)
                    .config(new VersioningConfiguration(VersioningConfiguration.Status.ENABLED, null))
                    .build());
        } catch (Exception e) {
            throw new RuntimeException("Failed to enable versioning on the media bucket", e);
        }
    }
}