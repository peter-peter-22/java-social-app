package com.example.object_storage;

import com.example.object_storage.MinioReplicationCluster.McResult;
import com.example.object_storage.MinioReplicationCluster.ObjectSnapshot;
import com.example.object_storage.MinioReplicationCluster.Site;
import com.example.object_storage.MinioReplicationCluster.VersionEntry;
import io.minio.GetBucketLifecycleArgs;
import io.minio.GetBucketReplicationArgs;
import io.minio.GetBucketVersioningArgs;
import io.minio.SetBucketLifecycleArgs;
import io.minio.SetBucketVersioningArgs;
import io.minio.errors.ErrorResponseException;
import io.minio.messages.AbortIncompleteMultipartUpload;
import io.minio.messages.Expiration;
import io.minio.messages.LifecycleRule;
import io.minio.messages.RuleFilter;
import io.minio.messages.Status;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import static com.example.object_storage.MinioReplicationCluster.CATCHUP_TIMEOUT;
import static com.example.object_storage.MinioReplicationCluster.NEGATIVE_SETTLE;
import static com.example.object_storage.MinioReplicationCluster.REPLICATE_FLAGS;
import static com.example.object_storage.MinioReplicationCluster.REPLICATION_TIMEOUT;
import static com.example.object_storage.MinioReplicationCluster.aliasPath;
import static com.example.object_storage.MinioReplicationCluster.bucketExists;
import static com.example.object_storage.MinioReplicationCluster.copy;
import static com.example.object_storage.MinioReplicationCluster.current;
import static com.example.object_storage.MinioReplicationCluster.deleteCurrent;
import static com.example.object_storage.MinioReplicationCluster.deleteVersion;
import static com.example.object_storage.MinioReplicationCluster.exists;
import static com.example.object_storage.MinioReplicationCluster.makeBucket;
import static com.example.object_storage.MinioReplicationCluster.put;
import static com.example.object_storage.MinioReplicationCluster.putRefusingReplacement;
import static com.example.object_storage.MinioReplicationCluster.setTags;
import static com.example.object_storage.MinioReplicationCluster.uploadRefusingReplacement;
import static com.example.object_storage.MinioReplicationCluster.versionBytes;
import static com.example.object_storage.MinioReplicationCluster.versions;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

/**
 * Certificate suite for MinIO/Silo per-bucket replication on the pinned images
 * {@code pgsty/silo:RELEASE.2026-11-12T00-00-00Z} and
 * {@code pgsty/mc:RELEASE.2026-11-12T00-00-00Z}.
 *
 * <p>It is an infrastructure compatibility test for the multi-region media plan: two fresh,
 * independent sites, one Docker network, no site replication. The {@code media} bucket is
 * versioned and replicated asynchronously in both directions with delete-marker and existing
 * object replication; the {@code staging} bucket stays regional and carries the lifecycle
 * configuration. In this order it certifies:
 *
 * <ol>
 *   <li>bucket creation is not site-replicated, versioning is required on both sides, and the
 *       two-way media rules are applied with mc;</li>
 *   <li>staging objects never replicate and the staging lifecycle configuration is local;</li>
 *   <li>media replication carries content, content type and tags both ways, versions, metadata
 *       updates, delete markers and versioned deletes;</li>
 *   <li>server-side copy/promote behavior, the conditional staging PutObject/UploadObject
 *       {@code If-None-Match: *} no-replacement guard, and catch-up after a site outage.</li>
 * </ol>
 *
 * <p>Scenarios are ordered because the last one kills and restarts a site. Every wait is a bounded
 * poll on an observable; a timeout appends both sites' buckets/versions, replication status, and
 * server logs. Run with {@code ./gradlew :object-storage:serviceVerificationTest}; the suite is
 * not part of {@code check}. Rules and measured results are recorded in
 * {@code src/serviceVerificationTest/AGENTS.md}.
 *
 * <p>Results measured on the pinned images (three consecutive green runs): bucket creation is not
 * site-replicated; versioning is required on source and target; media replication carries content,
 * content type, tags, versions, delete markers and versioned deletes both ways; staging stays
 * local and its lifecycle is local (AbortIncompleteMultipartUpload is dropped by the server, so
 * the global api stale upload settings of 24h/6h clean incomplete multipart uploads); server-side
 * copy carries content type/tags and replicates, a missing source fails NoSuchKey, destination
 * If-None-Match is ignored on this image which is accepted because permanent keys are fresh
 * asset-id keys; staging writes refuse replacement with a working PutObject/UploadObject
 * {@code If-None-Match: *} guard; catch-up after a peer restart completes in about a second
 * locally.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class MinioBucketReplicationVerificationTest {

    private static final String CONTENT_TYPE_A = "application/x-verification-a";
    private static final String CONTENT_TYPE_B = "application/x-verification-b";
    private static final String CONTENT_TYPE_V1 = "application/x-verification-v1";
    private static final String CONTENT_TYPE_V2 = "application/x-verification-v2";
    private static final String CONTENT_TYPE_STAGING = "application/x-verification-staging";

    private MinioReplicationCluster cluster;

    @TempDir
    Path tempDir;

    private String mediaObjectA;
    private String mediaObjectB;
    private String versionsKey;
    private byte[] versionOneContent;
    private byte[] versionTwoContent;
    private String copySourceKey;
    private String copyDestinationKey;
    private String catchUpUpdateKey;
    private String catchUpOutageKey;
    private String catchUpReverseKey;

    @BeforeAll
    void startCluster() {
        cluster = MinioReplicationCluster.start();
    }

    @AfterAll
    void stopCluster() {
        if (cluster != null) {
            cluster.close();
        }
    }

    @Test
    @Order(1)
    void bucketsAreRegionalAndVersioningIsRequiredForReplication() throws Exception {
        Site siteA = cluster.siteA();
        Site siteB = cluster.siteB();
        String media = cluster.mediaBucket();
        String staging = cluster.stagingBucket();
        try {
            assertThat(bucketExists(siteA, media)).isFalse();
            assertThat(bucketExists(siteB, media)).isFalse();
            assertThat(bucketExists(siteA, staging)).isFalse();

            makeBucket(siteA, media);
            makeBucket(siteB, media);
            makeBucket(siteA, staging);
            assertThat(bucketExists(siteA, media)).isTrue();
            assertThat(bucketExists(siteB, media)).isTrue();
            // Per-bucket replication is not site replication: a bucket created at one site does not
            // appear at the peer. The peer creates its own bucket explicitly.
            cluster.awaitStableAbsence("staging bucket to stay absent at site B", NEGATIVE_SETTLE,
                    () -> !bucketExists(siteB, staging));
            assertThat(versioningStatus(siteA, media))
                    .isNotEqualTo(io.minio.messages.VersioningConfiguration.Status.ENABLED);
            assertThat(versioningStatus(siteB, media))
                    .isNotEqualTo(io.minio.messages.VersioningConfiguration.Status.ENABLED);

            McResult sourceUnversioned = cluster.runMc("replicate", "add", aliasPath(siteA, media),
                    "--remote-bucket", cluster.remoteBucketUrl(siteB, media),
                    "--replicate", REPLICATE_FLAGS);
            assertThat(sourceUnversioned.succeeded()).as(sourceUnversioned.describe()).isFalse();
            assertThat(sourceUnversioned.output()).containsIgnoringCase("versioning");

            enableVersioning(siteA, media);
            McResult targetUnversioned = cluster.runMc("replicate", "add", aliasPath(siteA, media),
                    "--remote-bucket", cluster.remoteBucketUrl(siteB, media),
                    "--replicate", REPLICATE_FLAGS);
            assertThat(targetUnversioned.succeeded()).as(targetUnversioned.describe()).isFalse();
            assertThat(targetUnversioned.output()).containsIgnoringCase("versioning");

            enableVersioning(siteB, media);
            assertThat(versioningStatus(siteA, media))
                    .isEqualTo(io.minio.messages.VersioningConfiguration.Status.ENABLED);
            assertThat(versioningStatus(siteB, media))
                    .isEqualTo(io.minio.messages.VersioningConfiguration.Status.ENABLED);

            // Each site owns a local staging bucket too; it is not versioned and never replicated.
            makeBucket(siteB, staging);
            assertThat(bucketExists(siteB, staging)).isTrue();
            assertThat(versioningStatus(siteB, staging))
                    .isNotEqualTo(io.minio.messages.VersioningConfiguration.Status.ENABLED);

            // The two-way rules are applied by the production deployment bootstrap script
            // (configure-minio-replication.bash), not by ad-hoc mc commands in the test.
            McResult siteABootstrap = cluster.runReplicationBootstrap(siteA);
            assertThat(siteABootstrap.succeeded()).as(siteABootstrap.describe()).isTrue();
            McResult siteBBootstrap = cluster.runReplicationBootstrap(siteB);
            assertThat(siteBBootstrap.succeeded()).as(siteBBootstrap.describe()).isTrue();
            // Idempotency: a repeated regional bootstrap updates its existing rule instead of adding
            // a duplicate with a colliding priority.
            McResult repeatedBootstrap = cluster.runReplicationBootstrap(siteA);
            assertThat(repeatedBootstrap.succeeded()).as(repeatedBootstrap.describe()).isTrue();
            assertThat(repeatedBootstrap.output()).contains("Updating media replication rule");
            assertReplicationRule(siteA, media);
            assertReplicationRule(siteB, media);

            McResult stagingRules = cluster.runMc("replicate", "ls", aliasPath(siteA, staging));
            assertThat(stagingRules.succeeded()).as(stagingRules.describe()).isFalse();
            assertThat(stagingRules.output()).containsIgnoringCase("not set");
            System.out.println("[verification] media buckets versioned and two-way bucket replication "
                    + "configured with " + REPLICATE_FLAGS + "; staging bucket has no replication rule");
        } catch (RuntimeException | Error e) {
            System.out.println(cluster.diagnostics("setup"));
            throw e;
        }
    }

    @Test
    @Order(2)
    void stagingIsRegionalAndNeverReplicates() {
        Site siteA = cluster.siteA();
        Site siteB = cluster.siteB();
        String staging = cluster.stagingBucket();
        String media = cluster.mediaBucket();
        String key = "staging/" + UUID.randomUUID();
        byte[] content = "staging-only-content".getBytes(StandardCharsets.UTF_8);
        Map<String, String> tags = Map.of("local", "site-a");

        put(siteA.client(), staging, key, content, CONTENT_TYPE_STAGING, tags);
        assertThat(exists(siteA.client(), staging, key)).isTrue();

        // The peer has its own local staging bucket, but neither bucket creation nor staging
        // objects replicate: only the media bucket carries a replication rule.
        cluster.awaitStableAbsence("staging object to stay absent from site B staging and both media buckets",
                NEGATIVE_SETTLE, () -> !exists(siteB.client(), staging, key)
                        && !exists(siteA.client(), media, key)
                        && !exists(siteB.client(), media, key));
        System.out.println("[verification] staging object stayed local: no replication rule, no peer copy");
    }

    @Test
    @Order(3)
    void stagingLifecycleIsConfiguredLocally() throws Exception {
        Site siteA = cluster.siteA();
        Site siteB = cluster.siteB();
        String staging = cluster.stagingBucket();
        String media = cluster.mediaBucket();
        int days = 1;

        // Pinned image measurement: a rule that also carries AbortIncompleteMultipartUpload is
        // accepted only because of its Expiration action, and the abort action is dropped on read
        // back. MinIO/Silo does not support AbortIncompleteMultipartUpload in bucket lifecycle.
        LifecycleRule probe = new LifecycleRule(
                Status.ENABLED,
                new AbortIncompleteMultipartUpload(days),
                new Expiration((ZonedDateTime) null, days, null),
                new RuleFilter(""),
                "staging-expire-and-abort-probe",
                null,
                null,
                null);
        siteA.client().setBucketLifecycle(SetBucketLifecycleArgs.builder()
                .bucket(staging)
                .config(new io.minio.messages.LifecycleConfiguration(List.of(probe)))
                .build());
        var probeBack = siteA.client().getBucketLifecycle(GetBucketLifecycleArgs.builder()
                .bucket(staging).build());
        assertThat(probeBack.rules()).hasSize(1);
        assertThat(probeBack.rules().getFirst().expiration().days()).isEqualTo(days);
        assertThat(probeBack.rules().getFirst().abortIncompleteMultipartUpload()).isNull();

        // The supported staging rule expires every staging object; incomplete multipart uploads
        // are purged by the server-global api stale_uploads_* settings instead.
        LifecycleRule rule = new LifecycleRule(
                Status.ENABLED,
                null,
                new Expiration((ZonedDateTime) null, days, null),
                new RuleFilter(""),
                "staging-expire-all",
                null,
                null,
                null);
        siteA.client().setBucketLifecycle(SetBucketLifecycleArgs.builder()
                .bucket(staging)
                .config(new io.minio.messages.LifecycleConfiguration(List.of(rule)))
                .build());

        var readBack = siteA.client().getBucketLifecycle(GetBucketLifecycleArgs.builder()
                .bucket(staging).build());
        assertThat(readBack.rules()).hasSize(1);
        LifecycleRule stored = readBack.rules().getFirst();
        assertThat(stored.status()).isEqualTo(Status.ENABLED);
        assertThat(stored.expiration()).isNotNull();
        assertThat(stored.expiration().days()).isEqualTo(days);
        assertThat(stored.abortIncompleteMultipartUpload()).isNull();
        assertThat(stored.id()).isEqualTo("staging-expire-all");

        McResult ilmList = cluster.mcOrFail("list staging lifecycle rules",
                "ilm", "rule", "ls", "--json", aliasPath(siteA, staging));
        assertThat(ilmList.output()).contains("staging-expire-all").contains("\"Days\":1");

        McResult apiConfig = cluster.mcOrFail("read api config",
                "admin", "config", "get", siteA.alias(), "api");
        assertThat(apiConfig.output()).contains("stale_uploads_expiry=24h");
        assertThat(apiConfig.output()).contains("stale_uploads_cleanup_interval=6h");

        // Lifecycle is a bucket-level, site-local setting: the peer staging bucket and the media
        // bucket do not inherit it. The Minio client maps NoSuchLifecycleConfiguration to null.
        assertThat(siteB.client().getBucketLifecycle(GetBucketLifecycleArgs.builder()
                .bucket(staging).build())).isNull();
        assertThat(siteA.client().getBucketLifecycle(GetBucketLifecycleArgs.builder()
                .bucket(media).build())).isNull();
        System.out.println("[verification] staging lifecycle: expire-days=" + days + " kept locally; "
                + "AbortIncompleteMultipartUpload dropped by pinned image (global api "
                + "stale_uploads_expiry=24h, stale_uploads_cleanup_interval=6h; not replicated)");
    }

    @Test
    @Order(4)
    void mediaReplicationCarriesContentTypeAndTagsFromAToB() {
        Site siteA = cluster.siteA();
        Site siteB = cluster.siteB();
        String media = cluster.mediaBucket();
        mediaObjectA = "media/a-" + UUID.randomUUID();
        byte[] content = ("a-to-b-" + UUID.randomUUID()).getBytes(StandardCharsets.UTF_8);
        Map<String, String> tags = Map.of("origin", "site-a");

        put(siteA.client(), media, mediaObjectA, content, CONTENT_TYPE_A, tags);
        assertThat(exists(siteA.client(), media, mediaObjectA)).isTrue();
        ObjectSnapshot source = current(siteA.client(), media, mediaObjectA);
        assertThat(source.bytes()).isEqualTo(content);
        assertThat(source.contentType()).isEqualTo(CONTENT_TYPE_A);
        assertThat(source.tags()).isEqualTo(tags);

        awaitObjectAt(siteB, media, mediaObjectA, content, CONTENT_TYPE_A, tags, REPLICATION_TIMEOUT);
        System.out.println("[verification] A->B replicated media object " + mediaObjectA
                + ": bytes, content type and tags match");
    }

    @Test
    @Order(5)
    void mediaReplicationCarriesContentTypeAndTagsFromBToA() {
        Site siteA = cluster.siteA();
        Site siteB = cluster.siteB();
        String media = cluster.mediaBucket();
        mediaObjectB = "media/b-" + UUID.randomUUID();
        byte[] content = ("b-to-a-" + UUID.randomUUID()).getBytes(StandardCharsets.UTF_8);
        Map<String, String> tags = Map.of("origin", "site-b");

        put(siteB.client(), media, mediaObjectB, content, CONTENT_TYPE_B, tags);
        assertThat(exists(siteB.client(), media, mediaObjectB)).isTrue();

        awaitObjectAt(siteA, media, mediaObjectB, content, CONTENT_TYPE_B, tags, REPLICATION_TIMEOUT);
        System.out.println("[verification] B->A replicated media object " + mediaObjectB
                + ": bytes, content type and tags match");
    }

    @Test
    @Order(6)
    void versionsAndMetadataUpdatesReplicate() {
        Site siteA = cluster.siteA();
        Site siteB = cluster.siteB();
        String media = cluster.mediaBucket();
        versionsKey = "versions/" + UUID.randomUUID();
        versionOneContent = ("version-one-" + UUID.randomUUID()).getBytes(StandardCharsets.UTF_8);
        versionTwoContent = ("version-two-" + UUID.randomUUID()).getBytes(StandardCharsets.UTF_8);
        Map<String, String> versionOneTags = Map.of("rev", "one");
        Map<String, String> versionTwoTags = Map.of("rev", "two");

        put(siteA.client(), media, versionsKey, versionOneContent, CONTENT_TYPE_V1, versionOneTags);
        awaitObjectAt(siteB, media, versionsKey, versionOneContent, CONTENT_TYPE_V1, versionOneTags,
                REPLICATION_TIMEOUT);

        put(siteA.client(), media, versionsKey, versionTwoContent, CONTENT_TYPE_V2, versionTwoTags);
        awaitObjectAt(siteB, media, versionsKey, versionTwoContent, CONTENT_TYPE_V2, versionTwoTags,
                REPLICATION_TIMEOUT);

        List<VersionEntry> versionsA = versions(siteA.client(), media, versionsKey);
        List<VersionEntry> versionsB = versions(siteB.client(), media, versionsKey);
        assertThat(versionsA.stream().filter(v -> !v.deleteMarker()).count()).isEqualTo(2);
        assertThat(versionsB.stream().filter(v -> !v.deleteMarker()).count()).isEqualTo(2);
        VersionEntry currentB = versionsB.stream().filter(VersionEntry::latest).findFirst().orElseThrow();
        assertThat(currentB.deleteMarker()).isFalse();
        VersionEntry previousB = versionsB.stream()
                .filter(v -> !v.latest() && !v.deleteMarker()).findFirst().orElseThrow();
        assertThat(versionBytes(siteB.client(), media, versionsKey, previousB.versionId()))
                .isEqualTo(versionOneContent);

        Map<String, String> updatedTags = Map.of("rev", "three");
        setTags(siteA.client(), media, versionsKey, updatedTags);
        cluster.await("tag update on " + versionsKey + " to replicate", REPLICATION_TIMEOUT, () -> {
            if (!exists(siteB.client(), media, versionsKey)) {
                return false;
            }
            ObjectSnapshot snapshot = current(siteB.client(), media, versionsKey);
            return Arrays.equals(snapshot.bytes(), versionTwoContent)
                    && Objects.equals(snapshot.contentType(), CONTENT_TYPE_V2)
                    && Objects.equals(snapshot.tags(), updatedTags);
        });
        System.out.println("[verification] versions and metadata updates replicated: two versions kept, "
                + "tag update visible, prior version readable at peer");
    }

    @Test
    @Order(7)
    void deleteMarkersAndVersionedDeletesReplicate() {
        Site siteA = cluster.siteA();
        Site siteB = cluster.siteB();
        String media = cluster.mediaBucket();
        String key = versionsKey;

        deleteCurrent(siteA.client(), media, key);
        assertThat(exists(siteA.client(), media, key)).isFalse();
        List<VersionEntry> sourceAfterDelete = versions(siteA.client(), media, key);
        assertThat(sourceAfterDelete.stream().anyMatch(v -> v.latest() && v.deleteMarker())).isTrue();
        assertThat(sourceAfterDelete.stream().filter(v -> !v.deleteMarker()).count())
                .isGreaterThanOrEqualTo(2);

        cluster.await("delete marker on " + key + " to replicate to site B", REPLICATION_TIMEOUT,
                () -> !exists(siteB.client(), media, key)
                        && versions(siteB.client(), media, key).stream()
                        .anyMatch(v -> v.latest() && v.deleteMarker()));
        assertThat(historyContains(siteB.client(), media, key, versionTwoContent)).isTrue();

        String versionOneId = versions(siteA.client(), media, key).stream()
                .filter(v -> !v.deleteMarker())
                .filter(v -> Arrays.equals(
                        versionBytes(siteA.client(), media, key, v.versionId()), versionOneContent))
                .map(VersionEntry::versionId)
                .findFirst()
                .orElseThrow();
        deleteVersion(siteA.client(), media, key, versionOneId);
        cluster.await("versioned delete of v1 on " + key + " to replicate to site B",
                REPLICATION_TIMEOUT, () -> !historyContains(siteB.client(), media, key, versionOneContent));
        assertThat(historyContains(siteB.client(), media, key, versionTwoContent)).isTrue();
        System.out.println("[verification] delete marker and versioned delete replicated; "
                + "remaining historical version still readable at peer");
    }

    @Test
    @Order(8)
    void serverSideCopyPromoteBehavior() {
        Site siteA = cluster.siteA();
        Site siteB = cluster.siteB();
        String media = cluster.mediaBucket();
        String staging = cluster.stagingBucket();
        copySourceKey = "staging/promote-" + UUID.randomUUID();
        copyDestinationKey = "media/promoted-" + UUID.randomUUID();
        byte[] sourceContent = ("promote-source-" + UUID.randomUUID()).getBytes(StandardCharsets.UTF_8);
        Map<String, String> sourceTags = Map.of("stage", "site-a");
        put(siteA.client(), staging, copySourceKey, sourceContent, CONTENT_TYPE_STAGING, sourceTags);

        // A server-side copy from the regional staging bucket to the media bucket is the promote
        // path: the destination is replicated after the copy.
        copy(siteA.client(), staging, copySourceKey, media, copyDestinationKey, Map.of());
        assertThat(exists(siteA.client(), media, copyDestinationKey)).isTrue();
        ObjectSnapshot copied = current(siteA.client(), media, copyDestinationKey);
        assertThat(copied.bytes()).isEqualTo(sourceContent);
        assertThat(copied.contentType()).isEqualTo(CONTENT_TYPE_STAGING);
        assertThat(copied.tags()).isEqualTo(sourceTags);
        awaitObjectAt(siteB, media, copyDestinationKey, sourceContent, CONTENT_TYPE_STAGING,
                sourceTags, REPLICATION_TIMEOUT);

        // A missing source fails instead of writing an empty destination object.
        String missingSource = "staging/missing-" + UUID.randomUUID();
        String missingDestination = "media/missing-" + UUID.randomUUID();
        Throwable missingFailure = catchThrowable(() -> copy(siteA.client(), staging, missingSource,
                media, missingDestination, Map.of()));
        assertThat(missingFailure).isNotNull();
        ErrorResponseException missingError = errorResponseOf(missingFailure);
        assertThat(missingError.errorResponse().code()).isEqualTo("NoSuchKey");
        assertThat(exists(siteA.client(), media, missingDestination)).isFalse();

        // Pinned image measurement: CopyObject ignores the destination If-None-Match condition
        // (honored only from Silo 2026-12-16, PR #370), so the copy overwrites. This is accepted:
        // permanent media keys are fresh asset-id keys and are never reused, and no pre-copy
        // existence check is added (it would be racy and unnecessary).
        long versionsBefore = versions(siteA.client(), media, copyDestinationKey).stream()
                .filter(v -> !v.deleteMarker()).count();
        String replacementSource = "staging/promote-replacement-" + UUID.randomUUID();
        byte[] replacementContent = ("promote-replacement-" + UUID.randomUUID()).getBytes(StandardCharsets.UTF_8);
        put(siteA.client(), staging, replacementSource, replacementContent, CONTENT_TYPE_STAGING, Map.of());
        Throwable ignoredGuard = catchThrowable(() -> copy(siteA.client(), staging, replacementSource,
                media, copyDestinationKey, Map.of("If-None-Match", "*")));
        assertThat(ignoredGuard)
                .as("pinned Silo 2026-11-12 ignores CopyObject destination If-None-Match")
                .isNull();
        assertThat(current(siteA.client(), media, copyDestinationKey).bytes()).isEqualTo(replacementContent);
        assertThat(versions(siteA.client(), media, copyDestinationKey).stream()
                .filter(v -> !v.deleteMarker()).count()).isEqualTo(versionsBefore + 1);
        awaitObjectAt(siteB, media, copyDestinationKey, replacementContent, CONTENT_TYPE_STAGING,
                Map.of(), REPLICATION_TIMEOUT);
        System.out.println("[verification] server-side copy: promote copied+replicated content type/tags, "
                + "missing source failed NoSuchKey; destination If-None-Match ignored on pinned image "
                + "(accepted: permanent keys are unique asset keys)");
    }

    @Test
    @Order(9)
    void stagingConditionalPutObjectPreventsReplacement() throws Exception {
        Site siteA = cluster.siteA();
        String staging = cluster.stagingBucket();
        byte[] smallOne = ("conditional-one-" + UUID.randomUUID()).getBytes(StandardCharsets.UTF_8);
        byte[] smallTwo = ("conditional-two-" + UUID.randomUUID()).getBytes(StandardCharsets.UTF_8);

        // Stream PutObject, single-part path.
        String streamKey = "staging/conditional-stream-" + UUID.randomUUID();
        putRefusingReplacement(siteA.client(), staging, streamKey, smallOne, CONTENT_TYPE_STAGING, Map.of());
        assertThat(current(siteA.client(), staging, streamKey).bytes()).isEqualTo(smallOne);
        Throwable streamFailure = catchThrowable(() -> putRefusingReplacement(
                siteA.client(), staging, streamKey, smallTwo, CONTENT_TYPE_STAGING, Map.of()));
        assertThat(errorResponseOf(streamFailure).errorResponse().code()).isEqualTo("PreconditionFailed");
        assertThat(current(siteA.client(), staging, streamKey).bytes()).isEqualTo(smallOne);

        // File UploadObject, small single-part path.
        Path smallFileOne = Files.write(tempDir.resolve("small-one.bin"), smallOne);
        Path smallFileTwo = Files.write(tempDir.resolve("small-two.bin"), smallTwo);
        String smallFileKey = "staging/conditional-file-" + UUID.randomUUID();
        uploadRefusingReplacement(siteA.client(), staging, smallFileKey, smallFileOne,
                CONTENT_TYPE_STAGING, Map.of());
        assertThat(current(siteA.client(), staging, smallFileKey).bytes()).isEqualTo(smallOne);
        Throwable smallFileFailure = catchThrowable(() -> uploadRefusingReplacement(
                siteA.client(), staging, smallFileKey, smallFileTwo, CONTENT_TYPE_STAGING, Map.of()));
        assertThat(errorResponseOf(smallFileFailure).errorResponse().code()).isEqualTo("PreconditionFailed");
        assertThat(current(siteA.client(), staging, smallFileKey).bytes()).isEqualTo(smallOne);

        // Above the 5 MiB multipart threshold: the SDK splits these into several parts.
        int largeSize = 6 * 1024 * 1024;
        byte[] largeOne = new byte[largeSize];
        Arrays.fill(largeOne, (byte) 1);
        byte[] largeTwo = new byte[largeSize];
        Arrays.fill(largeTwo, (byte) 2);

        String largeStreamKey = "staging/conditional-large-stream-" + UUID.randomUUID();
        putRefusingReplacement(siteA.client(), staging, largeStreamKey, largeOne,
                CONTENT_TYPE_STAGING, Map.of());
        assertThat(current(siteA.client(), staging, largeStreamKey).bytes()).isEqualTo(largeOne);
        Throwable largeStreamFailure = catchThrowable(() -> putRefusingReplacement(
                siteA.client(), staging, largeStreamKey, largeTwo, CONTENT_TYPE_STAGING, Map.of()));
        assertThat(errorResponseOf(largeStreamFailure).errorResponse().code()).isEqualTo("PreconditionFailed");
        assertThat(current(siteA.client(), staging, largeStreamKey).bytes()).isEqualTo(largeOne);

        Path largeFileOne = Files.write(tempDir.resolve("large-one.bin"), largeOne);
        Path largeFileTwo = Files.write(tempDir.resolve("large-two.bin"), largeTwo);
        String largeFileKey = "staging/conditional-large-file-" + UUID.randomUUID();
        uploadRefusingReplacement(siteA.client(), staging, largeFileKey, largeFileOne,
                CONTENT_TYPE_STAGING, Map.of());
        assertThat(current(siteA.client(), staging, largeFileKey).bytes()).isEqualTo(largeOne);
        Throwable largeFileFailure = catchThrowable(() -> uploadRefusingReplacement(
                siteA.client(), staging, largeFileKey, largeFileTwo, CONTENT_TYPE_STAGING, Map.of()));
        assertThat(errorResponseOf(largeFileFailure).errorResponse().code()).isEqualTo("PreconditionFailed");
        assertThat(current(siteA.client(), staging, largeFileKey).bytes()).isEqualTo(largeOne);

        System.out.println("[verification] staging conditional writes: single-part and multipart "
                + "PutObject/UploadObject refused replacement with PreconditionFailed");
    }

    @Test
    @Order(10)
    void replicationCatchesUpAfterPeerRestart() {
        Site siteA = cluster.siteA();
        Site siteB = cluster.siteB();
        String media = cluster.mediaBucket();
        catchUpUpdateKey = "catchup/update-" + UUID.randomUUID();
        catchUpOutageKey = "catchup/outage-" + UUID.randomUUID();
        catchUpReverseKey = "catchup/reverse-" + UUID.randomUUID();
        byte[] initial = ("catchup-initial-" + UUID.randomUUID()).getBytes(StandardCharsets.UTF_8);
        byte[] updated = ("catchup-updated-" + UUID.randomUUID()).getBytes(StandardCharsets.UTF_8);
        byte[] outage = ("catchup-outage-" + UUID.randomUUID()).getBytes(StandardCharsets.UTF_8);
        byte[] reverse = ("catchup-reverse-" + UUID.randomUUID()).getBytes(StandardCharsets.UTF_8);
        Map<String, String> initialTags = Map.of("phase", "initial");
        Map<String, String> updatedTags = Map.of("phase", "updated");
        Map<String, String> outageTags = Map.of("phase", "outage");
        Map<String, String> reverseTags = Map.of("phase", "reverse");

        put(siteA.client(), media, catchUpUpdateKey, initial, CONTENT_TYPE_A, initialTags);
        awaitObjectAt(siteB, media, catchUpUpdateKey, initial, CONTENT_TYPE_A, initialTags,
                REPLICATION_TIMEOUT);

        cluster.kill(siteB);
        try {
            put(siteA.client(), media, catchUpOutageKey, outage, CONTENT_TYPE_A, outageTags);
            put(siteA.client(), media, catchUpUpdateKey, updated, CONTENT_TYPE_A, updatedTags);
            assertThat(exists(siteA.client(), media, catchUpOutageKey)).isTrue();
            assertThat(current(siteA.client(), media, catchUpUpdateKey).bytes()).isEqualTo(updated);
        } finally {
            cluster.restart(siteB);
        }

        long catchUpStart = System.nanoTime();
        cluster.awaitReplicationTargetOnline(siteA, media);
        awaitObjectAt(siteB, media, catchUpOutageKey, outage, CONTENT_TYPE_A, outageTags,
                CATCHUP_TIMEOUT);
        awaitObjectAt(siteB, media, catchUpUpdateKey, updated, CONTENT_TYPE_A, updatedTags,
                CATCHUP_TIMEOUT);
        assertThat(historyContains(siteB.client(), media, catchUpUpdateKey, initial)).isTrue();

        put(siteB.client(), media, catchUpReverseKey, reverse, CONTENT_TYPE_B, reverseTags);
        awaitObjectAt(siteA, media, catchUpReverseKey, reverse, CONTENT_TYPE_B, reverseTags,
                CATCHUP_TIMEOUT);
        long catchUpMillis = (System.nanoTime() - catchUpStart) / 1_000_000;
        System.out.println("[verification] catch-up after peer restart (" + catchUpMillis
                + " ms): outage object and update replicated A->B, reverse write replicated B->A");
    }

    @Test
    @Order(11)
    void finalReplicationStateIsOnlineAndConverged() throws Exception {
        Site siteA = cluster.siteA();
        Site siteB = cluster.siteB();
        String media = cluster.mediaBucket();
        assertReplicationRule(siteA, media);
        assertReplicationRule(siteB, media);
        McResult statusA = cluster.awaitReplicationTargetOnline(siteA, media);
        McResult statusB = cluster.mcOrFail("read final replication status of site B",
                "replicate", "status", "--json", aliasPath(siteB, media));
        System.out.println("[verification] final site A replication status:\n" + statusA.output());
        System.out.println("[verification] final site B replication status:\n" + statusB.output());

        assertSameCurrent(siteA, siteB, media, mediaObjectA);
        assertSameCurrent(siteA, siteB, media, mediaObjectB);
        assertSameCurrent(siteA, siteB, media, copyDestinationKey);
        assertSameCurrent(siteA, siteB, media, catchUpUpdateKey);
        assertSameCurrent(siteA, siteB, media, catchUpOutageKey);
        assertSameCurrent(siteA, siteB, media, catchUpReverseKey);
        assertThat(exists(siteA.client(), media, versionsKey)).isFalse();
        assertThat(exists(siteB.client(), media, versionsKey)).isFalse();
        assertThat(historyContains(siteA.client(), media, versionsKey, versionTwoContent)).isTrue();
        assertThat(historyContains(siteB.client(), media, versionsKey, versionTwoContent)).isTrue();
        System.out.println("[verification] final convergence: every probe object matches at both sites");
    }

    private void awaitObjectAt(Site site, String bucket, String key, byte[] content,
                               String contentType, Map<String, String> tags, Duration timeout) {
        Map<String, String> expectedTags = tags == null ? Map.of() : tags;
        cluster.await(site.name() + " " + bucket + "/" + key + " to match the replicated object",
                timeout, () -> {
                    if (!exists(site.client(), bucket, key)) {
                        return false;
                    }
                    ObjectSnapshot snapshot = current(site.client(), bucket, key);
                    return Arrays.equals(snapshot.bytes(), content)
                            && Objects.equals(snapshot.contentType(), contentType)
                            && Objects.equals(snapshot.tags(), expectedTags);
                });
    }

    private static void enableVersioning(Site site, String bucket) throws Exception {
        site.client().setBucketVersioning(SetBucketVersioningArgs.builder()
                .bucket(bucket)
                .config(new io.minio.messages.VersioningConfiguration(
                        io.minio.messages.VersioningConfiguration.Status.ENABLED, null))
                .build());
    }

    private static io.minio.messages.VersioningConfiguration.Status versioningStatus(Site site, String bucket)
            throws Exception {
        return site.client().getBucketVersioning(GetBucketVersioningArgs.builder()
                .bucket(bucket).build()).status();
    }

    private static void assertReplicationRule(Site site, String bucket) throws Exception {
        var configuration = site.client().getBucketReplication(GetBucketReplicationArgs.builder()
                .bucket(bucket).build());
        assertThat(configuration.rules()).hasSize(1);
        var rule = configuration.rules().getFirst();
        assertThat(rule.status()).isEqualTo(Status.ENABLED);
        assertThat(rule.deleteMarkerReplication()).isNotNull();
        assertThat(rule.deleteMarkerReplication().status()).isEqualTo(Status.ENABLED);
        assertThat(rule.deleteReplication()).isNotNull();
        assertThat(rule.deleteReplication().status()).isEqualTo(Status.ENABLED);
        assertThat(rule.existingObjectReplication()).isNotNull();
        assertThat(rule.existingObjectReplication().status()).isEqualTo(Status.ENABLED);
        assertThat(rule.destination().bucketArn()).endsWith(":" + bucket);
    }

    private static boolean historyContains(io.minio.MinioClient client, String bucket, String key,
                                           byte[] content) {
        return versions(client, bucket, key).stream()
                .filter(v -> !v.deleteMarker())
                .anyMatch(v -> Arrays.equals(versionBytes(client, bucket, key, v.versionId()), content));
    }

    private void assertSameCurrent(Site first, Site second, String bucket, String key) {
        ObjectSnapshot left = current(first.client(), bucket, key);
        ObjectSnapshot right = current(second.client(), bucket, key);
        assertThat(left.bytes()).isEqualTo(right.bytes());
        assertThat(left.contentType()).isEqualTo(right.contentType());
        assertThat(left.tags()).isEqualTo(right.tags());
    }

    private static ErrorResponseException errorResponseOf(Throwable failure) {
        assertThat(failure).as("expected an error response failure").isNotNull();
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof ErrorResponseException error) {
                return error;
            }
        }
        throw new AssertionError("no ErrorResponseException in cause chain of " + failure, failure);
    }
}







