package com.example.object_storage;

import com.example.media.contract.asset.AssetPlacement;
import com.example.media.contract.object.ObjectAlreadyExistsException;
import com.example.media.contract.object.ObjectMove;
import com.example.media.contract.object.ObjectPrefix;
import com.example.media.contract.object.ObjectRef;
import com.example.media.contract.port.ObjectStore;
import com.example.object_storage.regional.MinioConfig;
import com.example.object_storage.regional.MinioProperties;
import io.minio.GetBucketLifecycleArgs;
import io.minio.GetBucketPolicyArgs;
import io.minio.GetBucketVersioningArgs;
import io.minio.GetObjectTagsArgs;
import io.minio.StatObjectArgs;
import io.minio.errors.ErrorResponseException;
import io.minio.messages.Status;
import io.minio.messages.VersioningConfiguration;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The port contract of {@link ObjectStore}, exercised against the Minio adapter.
 * The staging bucket holds temporary upload and worker objects; promotion copies kept objects
 * server-side into the versioned media bucket and deletes the staging object. Staging objects
 * carry no tags: the staging lifetime is a bucket lifecycle rule, not a per-object tag.
 */
@SpringBootTest
@NullMarked
public class MinioObjectStoreIT extends MinioIntegrationTest {
    private static final String CONTENT_TYPE = "text/plain";
    private static final String STAGING_BUCKET = "staging";
    private static final String MEDIA_BUCKET = "media";

    @Autowired
    private ObjectStore objectStore;
    @Autowired
    private MinioConfig minioConfig;
    @Autowired
    private MinioProperties minioProperties;

    @TempDir
    Path tempDir;

    @Test
    void placementsReadTheConfiguredRegionAndBuckets() {
        assertThat(objectStore.homePlacement()).isEqualTo(new AssetPlacement("test", MEDIA_BUCKET));
        assertThat(objectStore.stagingPlacement()).isEqualTo(new AssetPlacement("test", STAGING_BUCKET));
    }

    @Test
    void reconciliationConfiguresTheStagingLifecycleAndTheMediaVersioning() throws Exception {
        var lifecycle = minioConfig.getClient("test").getBucketLifecycle(
                GetBucketLifecycleArgs.builder().bucket(STAGING_BUCKET).build());
        assertThat(lifecycle).isNotNull();
        assertThat(lifecycle.rules()).hasSize(1);
        var rule = lifecycle.rules().getFirst();
        assertThat(rule.status()).isEqualTo(Status.ENABLED);
        assertThat(rule.expiration()).isNotNull();
        assertThat(rule.expiration().days()).isEqualTo(1);
        // The pinned image drops AbortIncompleteMultipartUpload; the global api stale upload
        // settings clean incomplete multipart uploads instead.
        assertThat(rule.abortIncompleteMultipartUpload()).isNull();
        assertThat(minioConfig.getClient("test").getBucketVersioning(
                GetBucketVersioningArgs.builder().bucket(MEDIA_BUCKET).build()).status())
                .isEqualTo(VersioningConfiguration.Status.ENABLED);
    }

    @Test
    void reconciliationLeavesBothBucketsPrivate() throws Exception {
        var client = minioConfig.getClient("test");
        for (var bucket : List.of(STAGING_BUCKET, MEDIA_BUCKET)) {
            // The SDK maps NoSuchBucketPolicy to an empty policy: no anonymous policy is set.
            assertThat(client.getBucketPolicy(GetBucketPolicyArgs.builder().bucket(bucket).build()))
                    .as("bucket policy of %s", bucket)
                    .isEmpty();
        }

        var ref = stagingPrefix().resolve("private.txt");
        var source = new ClassPathResource("test.txt").getFile().toPath();
        objectStore.put(ref, source, CONTENT_TYPE);

        // A client without credentials must not be able to read a stored object.
        var request = HttpRequest.newBuilder(
                        URI.create(minioProperties.regions().getFirst().endpoint()
                                + "/" + ref.bucket() + "/" + ref.key()))
                .GET()
                .timeout(Duration.ofSeconds(10))
                .build();
        try (var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()) {
            var response = http.send(request, HttpResponse.BodyHandlers.discarding());
            assertThat(response.statusCode()).isEqualTo(403);
        }
    }

    @Test
    void writesReadsAndDeletesAStagingObjectFromAStream() throws IOException {
        var ref = stagingPrefix().resolve("original.jpg");
        var content = Files.readAllBytes(new ClassPathResource("test.txt").getFile().toPath());

        assertThat(objectStore.exists(ref)).isFalse();
        try (var data = new ByteArrayInputStream(content)) {
            objectStore.put(ref, data, content.length, CONTENT_TYPE);
        }
        assertThat(objectStore.exists(ref)).isTrue();

        try (var read = objectStore.get(ref)) {
            assertThat(read.readAllBytes()).isEqualTo(content);
        }

        objectStore.delete(ref);
        assertThat(objectStore.exists(ref)).isFalse();
    }

    @Test
    void writesAndDownloadsAStagingObjectFromAFile() throws IOException {
        var ref = stagingPrefix().resolve("original.jpg");
        var source = new ClassPathResource("test.txt").getFile().toPath();
        var content = Files.readAllBytes(source);
        var target = tempDir.resolve("downloaded.txt");

        objectStore.put(ref, source, CONTENT_TYPE);
        assertThat(objectStore.exists(ref)).isTrue();
        objectStore.download(ref, target);

        assertThat(Files.readAllBytes(target)).isEqualTo(content);
    }

    @Test
    void refusesToOverwriteAnExistingStagingObject() throws IOException {
        var ref = stagingPrefix().resolve("original.jpg");
        var source = new ClassPathResource("test.txt").getFile().toPath();
        objectStore.put(ref, source, CONTENT_TYPE);

        try (var data = new ByteArrayInputStream(new byte[]{1})) {
            assertThatThrownBy(() -> objectStore.put(ref, data, 1, CONTENT_TYPE))
                    .isInstanceOf(ObjectAlreadyExistsException.class);
        }
        assertThatThrownBy(() -> objectStore.put(ref, source, CONTENT_TYPE))
                .isInstanceOf(ObjectAlreadyExistsException.class);
    }

    @Test
    void stagingObjectsCarryNoTags() throws Exception {
        var ref = stagingPrefix().resolve("original.jpg");
        var source = new ClassPathResource("test.txt").getFile().toPath();
        objectStore.put(ref, source, CONTENT_TYPE);

        assertThat(tagsOf(ref)).isEmpty();
    }

    @Test
    void promoteCopiesAStagingObjectToTheMediaBucketAndDeletesTheStagingObject() throws Exception {
        var assetId = UUID.randomUUID().toString();
        var source = new ObjectPrefix("test", STAGING_BUCKET, assetId).resolve("original.jpg");
        var destination = new ObjectPrefix("test", MEDIA_BUCKET, assetId).resolve("original.jpg");
        var content = Files.readAllBytes(new ClassPathResource("test.txt").getFile().toPath());
        try (var data = new ByteArrayInputStream(content)) {
            objectStore.put(source, data, content.length, CONTENT_TYPE);
        }

        objectStore.promote(List.of(new ObjectMove(source, destination)));

        assertThat(objectStore.exists(source)).isFalse();
        assertThat(objectStore.exists(destination)).isTrue();
        try (var read = objectStore.get(destination)) {
            assertThat(read.readAllBytes()).isEqualTo(content);
        }
        var stat = minioConfig.getClient("test").statObject(StatObjectArgs.builder()
                .bucket(destination.bucket()).object(destination.key()).build());
        assertThat(stat.contentType()).isEqualTo(CONTENT_TYPE);
        assertThat(tagsOf(destination)).isEmpty();
    }

    @Test
    void promoteCopiesEveryObjectOfADirectoryAsset() throws Exception {
        var assetId = UUID.randomUUID().toString();
        var staging = new ObjectPrefix("test", STAGING_BUCKET, assetId);
        var media = new ObjectPrefix("test", MEDIA_BUCKET, assetId);
        var source = new ClassPathResource("test.txt").getFile().toPath();
        var first = staging.resolve("master.m3u8");
        var second = staging.resolve("var-single/segment-0.m4s");
        objectStore.put(first, source, "application/vnd.apple.mpegurl");
        objectStore.put(second, source, "video/iso.segment");

        objectStore.promote(List.of(
                new ObjectMove(first, media.resolve("master.m3u8")),
                new ObjectMove(second, media.resolve("var-single/segment-0.m4s"))));

        assertThat(objectStore.exists(first)).isFalse();
        assertThat(objectStore.exists(second)).isFalse();
        assertThat(objectStore.exists(media.resolve("master.m3u8"))).isTrue();
        assertThat(objectStore.exists(media.resolve("var-single/segment-0.m4s"))).isTrue();
    }

    @Test
    void promoteFailsWhenTheStagingSourceIsMissingAndWritesNothing() {
        var assetId = UUID.randomUUID().toString();
        var missing = new ObjectPrefix("test", STAGING_BUCKET, assetId).resolve("missing.jpg");
        var destination = new ObjectPrefix("test", MEDIA_BUCKET, assetId).resolve("missing.jpg");

        assertThatThrownBy(() -> objectStore.promote(List.of(new ObjectMove(missing, destination))))
                .isInstanceOfSatisfying(RuntimeException.class, failure -> assertThat(failure.getCause())
                        .isInstanceOfSatisfying(ErrorResponseException.class, cause -> assertThat(
                                cause.errorResponse().code()).isEqualTo("NoSuchKey")));
        assertThat(objectStore.exists(destination)).isFalse();
    }

    private static ObjectPrefix stagingPrefix() {
        return new ObjectPrefix("test", STAGING_BUCKET, UUID.randomUUID().toString());
    }

    private Map<String, String> tagsOf(ObjectRef ref) throws Exception {
        try {
            return minioConfig.getClient(ref.region()).getObjectTags(
                    GetObjectTagsArgs.builder().bucket(ref.bucket()).object(ref.key()).build()).get();
        } catch (ErrorResponseException e) {
            if ("NoSuchTagSet".equals(e.errorResponse().code()))
                return Map.of();
            throw e;
        }
    }
}
