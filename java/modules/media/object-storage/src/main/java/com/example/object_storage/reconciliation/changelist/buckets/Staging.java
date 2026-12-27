package com.example.object_storage.reconciliation.changelist.buckets;

import com.example.object_storage.reconciliation.MinioReconciliation;
import com.example.object_storage.regional.MinioProperties;
import io.minio.MinioClient;
import io.minio.SetBucketLifecycleArgs;
import io.minio.messages.Expiration;
import io.minio.messages.LifecycleConfiguration;
import io.minio.messages.LifecycleRule;
import io.minio.messages.RuleFilter;
import io.minio.messages.Status;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;

import java.time.ZonedDateTime;
import java.util.List;

/**
 * The regional staging bucket: temporary upload and worker objects, unversioned and never
 * replicated. Its lifecycle expires every object after the configured days.
 *
 * <p>The pinned Silo image drops {@code AbortIncompleteMultipartUpload} from a bucket lifecycle
 * rule, so incomplete multipart uploads are cleaned by the server-global {@code api} settings
 * ({@code stale_uploads_expiry} / {@code stale_uploads_cleanup_interval}). See
 * {@code src/serviceVerificationTest/AGENTS.md}.</p>
 */
@Component
@RequiredArgsConstructor
@EnableConfigurationProperties(MinioProperties.class)
class Staging extends MinioReconciliation {
    private static final String EXPIRATION_ALL_RULE_ID = "staging-expire-all";

    private final MinioProperties minioProperties;

    @Override
    public String getName() {
        return "Create the staging bucket";
    }

    @Override
    public void apply(MinioClient client) {
        var bucketName = minioProperties.staging().bucketName();
        var expirationDays = minioProperties.staging().expirationDays();

        // The bucket is private and unversioned by default: it stays regional and unreplicated.
        createBucketIfNotExists(client, bucketName);

        var rule = new LifecycleRule(
                Status.ENABLED,
                null,
                new Expiration((ZonedDateTime) null, expirationDays, null),
                new RuleFilter(""),
                EXPIRATION_ALL_RULE_ID,
                null,
                null,
                null);
        var config = new LifecycleConfiguration(List.of(rule));
        try {
            client.setBucketLifecycle(SetBucketLifecycleArgs.builder()
                    .bucket(bucketName)
                    .config(config)
                    .build());
        } catch (Exception e) {
            throw new RuntimeException("Failed to set the staging bucket lifecycle", e);
        }
    }
}