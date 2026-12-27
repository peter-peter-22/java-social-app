package com.example.media.api;

import com.example.media.api.security.UploadPermissionProperties;
import com.example.media.api.security.UploadPermissionTokenService;
import com.example.media.client.MediaAdminClient;
import com.example.media.client.MediaClient;
import com.example.media.contract.transformation.AspectRatio;
import com.example.media.contract.transformation.ImageEncoding;
import com.example.media.contract.transformation.ImageTransformationSpec;
import com.example.media.contract.transformation.VideoEncoding;
import com.example.media.contract.transformation.VideoTransformationSpec;
import com.example.media.contract.upload.UploadId;
import com.example.media.contract.upload.UploadPermission;
import com.example.media.contract.upload.UploadVisibility;
import com.sun.net.httpserver.HttpServer;
import io.minio.GetBucketLifecycleArgs;
import io.minio.GetBucketVersioningArgs;
import io.minio.GetObjectTagsArgs;
import io.minio.ListObjectsArgs;
import io.minio.MinioClient;
import io.minio.errors.ErrorResponseException;
import io.minio.messages.Status;
import io.minio.messages.VersioningConfiguration;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.io.ClassPathResource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import javax.imageio.ImageIO;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The behavior lock of the media API. It boots the API in-process on a real port and drives the
 * complete stack over HTTP only — no in-process ports, no registry internals: the
 * {@link MediaComposeStack} starts the worker, the database, the object storage, and RabbitMQ from
 * the deployment compose file. The journeys:
 * register {@code optimize} and {@code profile} as the admin, mint an upload permission (which
 * generates the upload id), upload an image with an incoming and an eager transformation and read
 * the results back (decoding the variant to lock its dimensions), the same upload over the queue
 * finalized by the worker, a corrupt source marked failed, and a variant object read by its path
 * relative to the variant (the image file and an HLS master playlist, track playlist, and segment),
 * the upload-permission enforcement (missing, expired, exhausted, unknown key id, foreign signature,
 * mismatched constraints), the private-read download tokens (closed without a token, a token opens
 * exactly one file (the original or one variant: one variant token opens every object of that
 * variant asset), an expired, foreign-key, foreign-upload, or stale-version token is rejected, a
 * deleted upload rejects the old token, and a token signed with the previous key of a rotation
 * still opens), the idempotent duplicate finalize through the upload primary key, and the upload id
 * travelling end to end (permission → upload → status → manifest → read URL). One command runs it:
 * {@code ./gradlew :media-api:integrationTest}.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.DEFINED_PORT)
@TestPropertySource(properties = {
        "minio.reconciliation.enabled=true",
        "media.admin-key=e2e-admin-key",
        "media.upload-permission.required=true",
        // The test stack runs a rotation: the current key signs, the previous one still verifies.
        "media.upload-permission.key-id=" + MediaComposeStack.UPLOAD_PERMISSION_KEY_ID,
        "media.upload-permission.private-key=" + MediaComposeStack.UPLOAD_PERMISSION_PRIVATE_KEY,
        "media.upload-permission.public-key=" + MediaComposeStack.UPLOAD_PERMISSION_PUBLIC_KEY,
        "media.upload-permission.previous-key-id=" + MediaComposeStack.PREVIOUS_UPLOAD_PERMISSION_KEY_ID,
        "media.upload-permission.previous-public-key=" + MediaComposeStack.PREVIOUS_UPLOAD_PERMISSION_PUBLIC_KEY,
        "media.upload-permission.clock-skew=0s",
        "media.download-token.secret=" + MediaComposeStack.DOWNLOAD_TOKEN_SECRET,
        "media.download-token.key-id=" + MediaComposeStack.DOWNLOAD_TOKEN_KEY_ID,
        "media.download-token.previous-secret=" + MediaComposeStack.PREVIOUS_DOWNLOAD_TOKEN_SECRET,
        "media.download-token.previous-key-id=" + MediaComposeStack.PREVIOUS_DOWNLOAD_TOKEN_KEY_ID,
        // Zero keeps the expiry journeys deterministic.
        "media.download-token.clock-skew=" + MediaComposeStack.DOWNLOAD_TOKEN_CLOCK_SKEW_SECONDS + "s"
})
public class EndToEndTest {

    static {
        // The stack must be up before the Spring context boots and runs the migrations.
        MediaComposeStack.start();
    }

    /** The outcome webhooks the API delivered to the stub social endpoint of this test. */
    private static final List<String> WEBHOOK_BODIES = new CopyOnWriteArrayList<>();

    private static final HttpServer WEBHOOK_SERVER = startWebhookStub();

    /** Points the API's outcome webhook at the stub server, which records every delivery. */
    @DynamicPropertySource
    static void socialWebhook(DynamicPropertyRegistry registry) {
        registry.add("media.social-webhook.url",
                () -> "http://127.0.0.1:" + WEBHOOK_SERVER.getAddress().getPort() + "/outcome");
    }

    private static HttpServer startWebhookStub() {
        try {
            var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/outcome", exchange -> {
                WEBHOOK_BODIES.add(new String(
                        exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                exchange.sendResponseHeaders(204, -1);
                exchange.close();
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException("could not start the outcome webhook stub", e);
        }
    }

    private static final String ADMIN_KEY = "e2e-admin-key";
    private static final String STAGING_BUCKET = "staging";
    private static final String MEDIA_BUCKET = "media";

    @LocalServerPort
    int port;

    MediaClient client;

    MediaAdminClient adminClient;

    @BeforeEach
    void createClients() {
        var url = "http://localhost:" + port;
        client = new MediaClient(RestClient.builder(), url);
        adminClient = new MediaAdminClient(RestClient.builder(), url, ADMIN_KEY);
    }

    @Test
    void contextLoads() {
    }

    /**
     * The staging bucket expires every object, carries no per-object tags, and the media bucket is
     * versioned. A failed upload leaves its staged original in the staging bucket untagged (the
     * lifecycle expires it; no upload row exists: the status is still PENDING).
     */
    @Test
    void stagingAndMediaBucketsAreConfiguredAndStagingObjectsStayUntagged() throws Exception {
        registerTransformations();
        var permission = webhookPermission(600);

        var result = client.uploadImage(
                request(permission, true), new byte[]{1, 2, 3}, "image.jpg", "image/jpeg");
        assertThat(result.async()).isTrue();
        awaitOutcome(permission.uploadId(), "FAILED", Duration.ofSeconds(90));
        // Nothing was registered before finalization: the failed upload has no finalized row.
        assertThat(status(permission.uploadId())).isEqualTo("PENDING");

        try (var minio = minio()) {
            var lifecycle = minio.getBucketLifecycle(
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
            assertThat(minio.getBucketVersioning(GetBucketVersioningArgs.builder()
                            .bucket(MEDIA_BUCKET).build()).status())
                    .isEqualTo(VersioningConfiguration.Status.ENABLED);

            var stagingKeys = listKeys(minio, STAGING_BUCKET);
            assertThat(stagingKeys).isNotEmpty();
            for (var key : stagingKeys)
                assertThat(tagsOf(minio, STAGING_BUCKET, key))
                        .as("staging object %s must not carry tags", key)
                        .isEmpty();
        }
    }

    /**
     * A completed upload is promoted: its kept objects live only in the media bucket (the staging
     * copy is deleted) and carry no tags.
     */
    @Test
    void aCompletedUploadExistsOnlyInTheMediaBucket() throws Exception {
        var bytes = "completed upload content".getBytes(StandardCharsets.UTF_8);
        var issued = adminClient.createUploadPermission(new MediaAdminClient.NewUploadPermission(
                "txt", "text/plain", (long) bytes.length, List.of(), null,
                UploadVisibility.PUBLIC, 600L, 1));

        try (var minio = minio()) {
            var mediaBefore = Set.copyOf(listKeys(minio, MEDIA_BUCKET));

            var result = client.uploadRaw(
                    new MediaClient.UploadRequest(issued.permission(), "txt", "text/plain",
                            bytes.length, null, null, null),
                    bytes, "document.txt", "text/plain");
            assertThat(result.uploadId()).isEqualTo(issued.uploadId());
            assertThat(result.version()).isNotNull();

            var stagingAfter = Set.copyOf(listKeys(minio, STAGING_BUCKET));
            var mediaAfter = Set.copyOf(listKeys(minio, MEDIA_BUCKET));
            var promoted = new HashSet<>(mediaAfter);
            promoted.removeAll(mediaBefore);
            assertThat(promoted).isNotEmpty();
            // The promoted keys live only in the media bucket: the staging copies are gone.
            assertThat(stagingAfter).doesNotContainAnyElementsOf(promoted);
            for (var key : promoted)
                assertThat(tagsOf(minio, MEDIA_BUCKET, key))
                        .as("promoted media object %s must not carry tags", key)
                        .isEmpty();
            // The completed upload is readable through the API (the original read path).
            var read = client.readRawOriginal(issued.uploadId(), "txt", versionOf(result));
            assertThat(read.content()).isEqualTo(bytes);
        }
    }

    @Test
    void rawUploadIsImmediatelyReadableAndPrivateReadsRequireACredential() {
        var bytes = "opaque raw content".getBytes(StandardCharsets.UTF_8);
        for (var visibility : UploadVisibility.values()) {
            var permission = adminClient.createUploadPermission(new MediaAdminClient.NewUploadPermission(
                    "txt", "text/plain", (long) bytes.length, List.of(), null, visibility, 600L, 1));
            var uploadId = permission.uploadId();
            var result = client.uploadRaw(new MediaClient.UploadRequest(permission.permission(), "txt",
                    "text/plain", bytes.length, null, null, null), bytes, "document.txt", "text/plain");
            assertThat(result.uploadId()).isEqualTo(uploadId);
            assertThat(result.async()).isFalse();
            var version = versionOf(result);
            assertThat(adminClient.uploadStatus(uploadId).status()).isEqualTo("SUCCESS");
            MediaClient.DownloadedImage file;
            if (visibility == UploadVisibility.PRIVATE) {
                assertForbidden(() -> client.readRawOriginal(uploadId, "txt", version));
                file = client.readRawOriginal(uploadId, "txt", version,
                        credential(downloadToken(uploadId, 600)));
            } else {
                file = client.readRawOriginal(uploadId, "txt", version);
            }
            assertThat(file.content()).isEqualTo(bytes);
            assertThat(file.contentType()).isEqualTo("text/plain");
            adminClient.deleteUpload(uploadId);
            assertThatThrownBy(() -> client.readRawOriginal(uploadId, "txt", version))
                    .isInstanceOfSatisfying(RestClientResponseException.class,
                            exception -> assertThat(exception.getStatusCode().value()).isEqualTo(404));
        }
    }

    /** The eager and incoming transformations run blocking, so the upload is readable when the response arrives. */
    @Test
    void blockingUploadThenRead() throws Exception {
        registerTransformations();
        var permission = permission(600);

        var result = client.uploadImage(
                request(permission, false), imageBytes(), "image.jpg", "image/jpeg");

        assertThat(result.uploadId()).isEqualTo(permission.uploadId());
        assertThat(result.async()).isFalse();
        assertThat(result.createdAt()).isNotNull();
        // A blocking upload is finalized, so the response exposes its read cache version.
        assertThat(result.version()).isNotNull();

        assertReadable(permission.uploadId(), versionOf(result));
        // The upload id is the manifest identity too: the social service snapshots this manifest.
        var manifest = adminClient.readUploadManifest(permission.uploadId());
        assertThat(manifest.uploadId()).isEqualTo(permission.uploadId());
        assertThat(manifest.variants()).extracting(variant -> variant.transformationName())
                .contains("profile");
    }

    /** The same upload over the queue: the API accepts it immediately and the worker finalizes it. */
    @Test
    void asyncUploadIsFinalizedByTheWorker() throws Exception {
        registerTransformations();
        var permission = permission(600);

        var result = client.uploadImage(
                request(permission, true), imageBytes(), "image.jpg", "image/jpeg");

        assertThat(result.uploadId()).isEqualTo(permission.uploadId());
        assertThat(result.async()).isTrue();
        // An async acceptance happens before the upload exists, so it exposes no version yet.
        assertThat(result.version()).isNull();

        awaitUntil(() -> "SUCCESS".equals(status(permission.uploadId())), Duration.ofSeconds(60),
                () -> "the async attempt of " + permission.uploadId().value() + " ended in "
                        + status(permission.uploadId()));

        // Once the attempt is successful, the status exposes the finalized upload's version.
        var version = adminClient.uploadStatus(permission.uploadId()).version();
        assertThat(version).isNotNull();

        assertReadable(permission.uploadId(), Objects.requireNonNull(version));
    }

    // ---- Video ----

    /** The blocking video journey: the MP4 result is finalized when the response arrives. */
    @Test
    void blockingVideoUploadThenRead() throws Exception {
        registerVideoTransformation();
        var permission = videoPermission(600);

        var result = client.uploadVideo(
                videoRequest(permission, false),
                videoBytes(), "video.mp4", "video/mp4");

        assertThat(result.uploadId()).isEqualTo(permission.uploadId());
        assertThat(result.async()).isFalse();
        assertThat(result.version()).isNotNull();

        assertVideoReadable(permission.uploadId(), versionOf(result));
    }

    /** The same video upload over the queue: the video worker finalizes it and calls back. */
    @Test
    void asyncVideoUploadIsFinalizedByTheWorker() throws Exception {
        registerVideoTransformation();
        var permission = videoPermission(600);

        var result = client.uploadVideo(
                videoRequest(permission, true),
                videoBytes(), "video.mp4", "video/mp4");

        assertThat(result.async()).isTrue();
        assertThat(result.version()).isNull();

        // Encoding a video is slower than an image: give the worker a generous budget.
        awaitUntil(() -> "SUCCESS".equals(status(permission.uploadId())), Duration.ofSeconds(180),
                () -> "the async video attempt of " + permission.uploadId().value() + " ended in "
                        + status(permission.uploadId()));

        var version = adminClient.uploadStatus(permission.uploadId()).version();
        assertThat(version).isNotNull();
        assertVideoReadable(permission.uploadId(), Objects.requireNonNull(version));
    }

    /**
     * The video failure lock: a corrupt source that declares a supported type fails in the worker,
     * no upload row is inserted, and the API reports the terminal FAILED outcome to the social
     * webhook with the job's upload id.
     */
    @Test
    void aCorruptVideoMarksTheAsyncAttemptFailed() {
        registerVideoTransformation();
        var permission = videoWebhookPermission(600);

        var result = client.uploadVideo(
                videoRequest(permission, true),
                new byte[]{1, 2, 3}, "video.mp4", "video/mp4");

        assertThat(result.async()).isTrue();

        awaitOutcome(permission.uploadId(), "FAILED", Duration.ofSeconds(180));
        assertThat(status(permission.uploadId())).isEqualTo("PENDING");
    }

    /**
     * The HLS variant is a directory of objects. An HLS player resolves the track playlist and the
     * segments relative to the URL of the master playlist, so each object is read by its relative
     * path under the variant.
     */
    @Test
    void blockingHlsUploadReadsEveryObjectByItsRelativePath() throws Exception {
        registerHlsTransformation();
        var permission = videoPermission(600, List.of("hls"));

        var result = client.uploadVideo(
                videoRequest(permission, List.of("hls"), false),
                videoBytes(), "video.mp4", "video/mp4");
        var uploadId = permission.uploadId();
        var version = versionOf(result);

        var master = client.readVideoVariantFile(uploadId, "hls", version, "master.m3u8");
        assertThat(master.contentType()).isEqualTo("application/vnd.apple.mpegurl");
        assertThat(text(master)).contains("#EXTM3U").contains("var-single/index.m3u8");

        var playlist = client.readVideoVariantFile(uploadId, "hls", version, "var-single/index.m3u8");
        assertThat(playlist.contentType()).isEqualTo("application/vnd.apple.mpegurl");
        assertThat(text(playlist)).contains("#EXTM3U").contains("#EXT-X-MAP");

        var segment = client.readVideoVariantFile(uploadId, "hls", version, "var-single/segment-0.m4s");
        assertThat(segment.contentType()).isEqualTo("video/iso.segment");
        assertThat(segment.content()).isNotEmpty();

        var initUri = java.util.regex.Pattern.compile("#EXT-X-MAP:URI=\"([^\"]+)\"")
                .matcher(text(playlist));
        assertThat(initUri.find()).isTrue();
        var init = client.readVideoVariantFile(uploadId, "hls", version, "var-single/" + initUri.group(1));
        assertThat(init.contentType()).isEqualTo("video/mp4");
        assertThat(init.content()).isNotEmpty();
    }

    /**
     * The failure lock: a corrupt source that declares a supported type fails in the worker, no
     * upload row is inserted, and the API reports the terminal FAILED outcome to the social
     * webhook with the job's upload id.
     */
    @Test
    void aCorruptSourceMarksTheAsyncAttemptFailed() {
        registerTransformations();
        var permission = webhookPermission(600);

        var result = client.uploadImage(
                request(permission, true), new byte[]{1, 2, 3}, "image.jpg", "image/jpeg");

        assertThat(result.async()).isTrue();

        awaitOutcome(permission.uploadId(), "FAILED", Duration.ofSeconds(90));
        assertThat(status(permission.uploadId())).isEqualTo("PENDING");
    }

    /**
     * The upload id travels end to end: the permission claims it, the upload response and the status
     * answer it, the manifest names it, and the success webhook reports it.
     */
    @Test
    void theSuccessWebhookCarriesTheUploadId() throws Exception {
        registerTransformations();
        var permission = webhookPermission(600);

        var result = client.uploadImage(
                request(permission, false), imageBytes(), "image.jpg", "image/jpeg");

        assertThat(result.uploadId()).isEqualTo(permission.uploadId());
        assertThat(adminClient.uploadStatus(permission.uploadId()).uploadId())
                .isEqualTo(permission.uploadId());
        awaitOutcome(permission.uploadId(), "SUCCEEDED", Duration.ofSeconds(30));
    }

    // ---- Upload permission enforcement ----

    /** The enforcement lock: an upload without a permission is rejected before anything is written. */
    @Test
    void uploadingWithoutAPermissionIsForbidden() throws Exception {
        registerTransformations();
        var content = imageBytes();

        assertForbidden(() -> client.uploadImage(
                publicRequest(false), content, "image.jpg", "image/jpeg"));
    }

    @Test
    void anExpiredPermissionIsForbidden() throws Exception {
        registerTransformations();
        var permission = permission(1);
        var content = imageBytes();

        // The permission lives one second: once it passes, the server clock rejects the token.
        Thread.sleep(1500);

        assertForbidden(() -> client.uploadImage(
                request(permission, false), content, "image.jpg", "image/jpeg"));
    }

    @Test
    void anExhaustedPermissionIsForbidden() throws Exception {
        registerTransformations();
        var permission = permission(600);
        var content = imageBytes();

        // The permission allows exactly one use: the first blocking upload spends and finalizes it.
        var accepted = client.uploadImage(request(permission, false), content, "image.jpg", "image/jpeg");
        assertThat(accepted.async()).isFalse();

        assertForbidden(() -> client.uploadImage(
                request(permission, false), content, "image.jpg", "image/jpeg"));
    }

    /**
     * A token that names the current key id but is signed by another private key is denied: the
     * Ed25519 signature does not verify under the configured public key.
     */
    @Test
    void aPermissionSignedByAnotherKeyIsForbidden() throws Exception {
        registerTransformations();
        var uploadId = UploadId.generate();
        var foreignKeyProperties = new UploadPermissionProperties(
                true, Duration.ofMinutes(10), Duration.ofHours(1), 1, 3,
                MediaComposeStack.UPLOAD_PERMISSION_KEY_ID,
                MediaComposeStack.PREVIOUS_UPLOAD_PERMISSION_PRIVATE_KEY,
                MediaComposeStack.PREVIOUS_UPLOAD_PERMISSION_PUBLIC_KEY,
                null, null, Duration.ZERO);
        var token = new UploadPermissionTokenService(foreignKeyProperties, Clock.systemUTC())
                .sign(claims(uploadId));

        assertForbidden(() -> client.uploadImage(
                new MediaClient.UploadRequest(token, "jpg", null, null, List.of("profile"), "optimize", false),
                imageBytes(), "image.jpg", "image/jpeg"));
    }

    /** A token whose claims name an unknown key id is denied before any signature work. */
    @Test
    void aPermissionWithAnUnknownKeyIdIsForbidden() throws Exception {
        registerTransformations();
        var uploadId = UploadId.generate();
        var unknownKeyProperties = new UploadPermissionProperties(
                true, Duration.ofMinutes(10), Duration.ofHours(1), 1, 3,
                "unknown-kid",
                MediaComposeStack.PREVIOUS_UPLOAD_PERMISSION_PRIVATE_KEY,
                MediaComposeStack.PREVIOUS_UPLOAD_PERMISSION_PUBLIC_KEY,
                null, null, Duration.ZERO);
        var token = new UploadPermissionTokenService(unknownKeyProperties, Clock.systemUTC())
                .sign(claims(uploadId));

        assertForbidden(() -> client.uploadImage(
                new MediaClient.UploadRequest(token, "jpg", null, null, List.of("profile"), "optimize", false),
                imageBytes(), "image.jpg", "image/jpeg"));
    }

    /**
     * The overlap of a key rotation keeps outstanding permissions alive: a token signed with the
     * previous private key still verifies after the current key changed.
     */
    @Test
    void aPermissionSignedWithThePreviousKeyIsAccepted() throws Exception {
        registerTransformations();
        var uploadId = UploadId.generate();
        var previousKeyProperties = new UploadPermissionProperties(
                true, Duration.ofMinutes(10), Duration.ofHours(1), 1, 3,
                MediaComposeStack.PREVIOUS_UPLOAD_PERMISSION_KEY_ID,
                MediaComposeStack.PREVIOUS_UPLOAD_PERMISSION_PRIVATE_KEY,
                MediaComposeStack.PREVIOUS_UPLOAD_PERMISSION_PUBLIC_KEY,
                null, null, Duration.ZERO);
        var token = new UploadPermissionTokenService(previousKeyProperties, Clock.systemUTC())
                .sign(claims(uploadId));

        var result = client.uploadImage(
                new MediaClient.UploadRequest(token, "jpg", null, null, List.of("profile"), "optimize", false),
                imageBytes(), "image.jpg", "image/jpeg");

        assertThat(result.uploadId()).isEqualTo(uploadId);
        assertThat(result.async()).isFalse();
    }

    @Test
    void anUploadThatDoesNotMatchThePermissionIsForbidden() throws Exception {
        registerTransformations();
        var content = imageBytes();
        // The permission allows the profile variant only; the request asks for another variant.
        var permission = permission(600);
        var mismatched = new MediaClient.UploadRequest(
                permission.token(), "jpg", null, null, List.of(), "optimize", false);

        assertForbidden(() -> client.uploadImage(mismatched, content, "image.jpg", "image/jpeg"));
    }

    @Test
    void anUploadLargerThanThePermissionIsForbidden() throws Exception {
        registerTransformations();
        var content = imageBytes();
        // One kibibyte is far below the fixture image.
        var permission = adminClient.createUploadPermission(new MediaAdminClient.NewUploadPermission(
                "jpg", null, 1024L, List.of("profile"), "optimize",
                UploadVisibility.PUBLIC, 600L, 1)).permission();

        assertForbidden(() -> client.uploadImage(
                new MediaClient.UploadRequest(permission, "jpg", null, null, List.of("profile"), "optimize", false),
                content, "image.jpg", "image/jpeg"));
    }

    // ---- Duplicate finalize ----

    /**
     * The upload id is the upload row's primary key, so a second upload of the same permission
     * (the same upload id) loses the finalize insert and returns the existing upload idempotently.
     */
    @Test
    void aRepeatedUploadOfTheSamePermissionReturnsTheExistingUploadIdempotently() throws Exception {
        registerTransformations();
        var issued = adminClient.createUploadPermission(new MediaAdminClient.NewUploadPermission(
                "jpg", null, null, List.of(), "optimize", UploadVisibility.PUBLIC, 600L, 2));
        var uploadId = issued.uploadId();
        var request = new MediaClient.UploadRequest(
                issued.permission(), "jpg", null, null, null, "optimize", false);

        var first = client.uploadImage(request, imageBytes(), "image.jpg", "image/jpeg");
        var second = client.uploadImage(request, imageBytes(), "image.jpg", "image/jpeg");

        assertThat(first.uploadId()).isEqualTo(uploadId);
        // The second finalize lost the upload primary-key insert: the existing upload is returned.
        assertThat(second.uploadId()).isEqualTo(uploadId);
        assertThat(second.version()).isEqualTo(first.version());
        assertThat(adminClient.uploadStatus(uploadId).version()).isEqualTo(first.version());
    }

    // ---- Private reads and download tokens ----

    /** A private upload is closed without a download token and opens with a valid one. */
    @Test
    void privateReadsWithAndWithoutADownloadToken() throws Exception {
        registerTransformations();
        var permission = permission(600, UploadVisibility.PRIVATE);
        var upload = uploadBlocking(permission);
        var uploadId = permission.uploadId();

        // Without a token the private upload is closed.
        assertForbidden(() -> client.readOriginal(uploadId, "jpg", versionOf(upload)));

        // Each file needs its own token: the original and the variant have different versions.
        var originalToken = downloadToken(uploadId, 600);
        var variantToken = downloadToken(uploadId, "profile", 600);
        assertThat(client.readOriginal(uploadId, "jpg", originalToken.version(), credential(originalToken)).content())
                .isNotEmpty();
        assertThat(client.readVariant(uploadId, "profile", "jpg", variantToken.version(), credential(variantToken))
                .content()).isNotEmpty();
    }

    /** One variant token opens every object of that variant asset (an HLS player needs this). */
    @Test
    void oneVariantTokenReadsEveryObjectOfThatVariantAsset() throws Exception {
        registerTransformations();
        var permission = permission(600, UploadVisibility.PRIVATE);
        uploadBlocking(permission);
        var uploadId = permission.uploadId();

        var originalToken = downloadToken(uploadId, 600);
        var variantToken = downloadToken(uploadId, "profile", 600);
        assertThat(client.readOriginal(uploadId, "jpg", originalToken.version(), credential(originalToken)).content())
                .isNotEmpty();
        assertThat(client.readVariant(uploadId, "profile", "jpg", variantToken.version(), credential(variantToken))
                .content()).isNotEmpty();
        assertThat(client.readVariantFile(
                        uploadId, "profile", variantToken.version(), "default.jpg", credential(variantToken))
                .content()).isNotEmpty();
        // The tokens do not cross file boundaries.
        assertForbidden(() -> client.readVariant(
                uploadId, "profile", "jpg", originalToken.version(), credential(originalToken)));
        assertForbidden(() -> client.readOriginal(uploadId, "jpg", variantToken.version(), credential(variantToken)));
    }

    @Test
    void anExpiredDownloadTokenIsForbidden() throws Exception {
        registerTransformations();
        var permission = permission(600, UploadVisibility.PRIVATE);
        uploadBlocking(permission);
        var uploadId = permission.uploadId();

        // The token lives one second: once it passes, the server clock rejects it.
        var token = downloadToken(uploadId, 1);
        Thread.sleep(1500);

        assertForbidden(() -> client.readOriginal(uploadId, "jpg", token.version(), credential(token)));
    }

    @Test
    void aDownloadTokenForAnotherUploadIsForbidden() throws Exception {
        registerTransformations();
        var permissionA = permission(600, UploadVisibility.PRIVATE);
        var permissionB = permission(600, UploadVisibility.PRIVATE);
        uploadBlocking(permissionA);
        var uploadB = uploadBlocking(permissionB);

        // The token is minted for upload A; it must not open upload B even with B's correct version.
        var token = downloadToken(permissionA.uploadId(), 600);
        assertForbidden(() -> client.readOriginal(
                permissionB.uploadId(), "jpg", versionOf(uploadB), credential(token)));
    }

    /** A token bound to one version cannot read another: the version is part of the signature. */
    @Test
    void aDownloadTokenForAnotherVersionIsForbidden() throws Exception {
        registerTransformations();
        var permission = permission(600, UploadVisibility.PRIVATE);
        uploadBlocking(permission);
        var uploadId = permission.uploadId();

        // The token is minted for the current version; presenting a stale version is rejected.
        var token = downloadToken(uploadId, 600);
        assertForbidden(() -> client.readOriginal(uploadId, "jpg", "999999999", credential(token)));
    }

    /**
     * The overlap of a key rotation keeps outstanding links alive: a token signed with the previous
     * key still reads the upload after the current key changed.
     */
    @Test
    void aDownloadTokenSignedWithThePreviousKeyIsAccepted() throws Exception {
        registerTransformations();
        var permission = permission(600, UploadVisibility.PRIVATE);
        var upload = uploadBlocking(permission);
        var uploadId = permission.uploadId();

        var token = previousKeyToken(uploadId, versionOf(upload), 600);

        assertThat(client.readOriginal(uploadId, "jpg", token.version(), credential(token)).content())
                .isNotEmpty();
    }

    /** A deleted upload stops authorizing its tokens: the row (and the read) is gone. */
    @Test
    void aDeletedUploadStopsAuthorizingItsTokens() throws Exception {
        registerTransformations();
        var permission = permission(600, UploadVisibility.PRIVATE);
        uploadBlocking(permission);
        var uploadId = permission.uploadId();
        var oldToken = downloadToken(uploadId, 600);

        adminClient.deleteUpload(uploadId);

        assertThatThrownBy(() -> client.readOriginal(uploadId, "jpg", oldToken.version(), credential(oldToken)))
                .isInstanceOfSatisfying(RestClientResponseException.class,
                        exception -> assertThat(exception.getStatusCode().value()).isEqualTo(404));
    }

    /** Uploads an image blocking and returns its finalized result, which carries the file version. */
    private MediaClient.UploadResult uploadBlocking(MintedPermission permission) throws Exception {
        return client.uploadImage(
                request(permission, false), imageBytes(), "image.jpg", "image/jpeg");
    }

    /**
     * The original file version of a finalized upload. A blocking upload and a successful status
     * always carry it; an async acceptance does not, so the journeys unwrap it at the point of use.
     */
    private static String versionOf(MediaClient.UploadResult upload) {
        return Objects.requireNonNull(upload.version(),
                "the upload is not finalized, so it carries no file version");
    }

    /** Mints a download token for the original file of the upload. */
    private MediaAdminClient.IssuedDownloadPermission downloadToken(UploadId uploadId, long expiresInSeconds) {
        return downloadToken(uploadId, null, expiresInSeconds);
    }

    /** Mints a download token for one file: the original, or the named variant when set. */
    private MediaAdminClient.IssuedDownloadPermission downloadToken(
            UploadId uploadId, @Nullable String transformation, long expiresInSeconds) {
        return adminClient.createDownloadPermission(
                new MediaAdminClient.NewDownloadPermission(uploadId, transformation, expiresInSeconds));
    }

    /**
     * A token signed with the previous key of the rotation, as it was issued before the key change:
     * the API signs only with the current key now, so the test computes the same HMAC itself.
     */
    private MediaAdminClient.IssuedDownloadPermission previousKeyToken(
            UploadId uploadId, String version, long expiresInSeconds) {
        var current = adminClient.createDownloadPermission(
                new MediaAdminClient.NewDownloadPermission(uploadId, null, expiresInSeconds));
        var expires = Instant.now().getEpochSecond() + expiresInSeconds;
        var canonical = "m2\nread\n" + MediaComposeStack.PREVIOUS_DOWNLOAD_TOKEN_KEY_ID + "\n"
                + uploadId.value() + "\n" + version + "\n" + expires;
        return new MediaAdminClient.IssuedDownloadPermission(
                uploadId,
                version,
                Instant.ofEpochSecond(expires),
                expires,
                hmacBase64Url(MediaComposeStack.PREVIOUS_DOWNLOAD_TOKEN_SECRET, canonical),
                MediaComposeStack.PREVIOUS_DOWNLOAD_TOKEN_KEY_ID);
    }

    /** The base64url HMAC-SHA256 of the canonical string under a base64 secret. */
    private static String hmacBase64Url(String base64Secret, String canonical) {
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(Base64.getDecoder().decode(base64Secret), "HmacSHA256"));
            return Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(mac.doFinal(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC-SHA256 is not available", e);
        }
    }

    /** The read credential of an issued download token. */
    private static MediaClient.DownloadCredential credential(MediaAdminClient.IssuedDownloadPermission token) {
        return new MediaClient.DownloadCredential(token.expires(), token.signature(), token.keyId());
    }

    /** The original was replaced by the incoming webp transformation and the profile variant is a square. */
    private void assertReadable(UploadId uploadId, String version) throws IOException {
        var original = client.readOriginal(uploadId, "jpg", version);
        assertThat(original.contentType()).isEqualTo("image/webp");
        assertThat(original.content()).isNotEmpty();

        var variant = client.readVariant(uploadId, "profile", "jpg", version);
        assertThat(variant.contentType()).isEqualTo("image/jpeg");
        var decoded = ImageIO.read(new ByteArrayInputStream(variant.content()));
        assertThat(decoded).isNotNull();
        // the profile transformation fills a 1:1 aspect ratio: the variant must be square
        assertThat(decoded.getWidth()).isEqualTo(decoded.getHeight());

        // The variant's only object is also readable by its path relative to the variant.
        var variantFile = client.readVariantFile(uploadId, "profile", version, "default.jpg");
        assertThat(variantFile.contentType()).isEqualTo("image/jpeg");
        assertThat(variantFile.content()).isEqualTo(variant.content());
    }

    /** The video upload is an MP4 that is readable as the original and as the preview variant. */
    private void assertVideoReadable(UploadId uploadId, String version) {
        var original = client.readVideo(uploadId, "mp4", version);
        assertThat(original.contentType()).isEqualTo("video/mp4");
        assertThat(original.content()).isNotEmpty();

        var variant = client.readVideoVariant(uploadId, "preview", "mp4", version);
        assertThat(variant.contentType()).isEqualTo("video/mp4");
        assertThat(variant.content()).isNotEmpty();

        // The MP4 variant's only object is also readable by its path relative to the variant.
        var variantFile = client.readVideoVariantFile(uploadId, "preview", version, "result.mp4");
        assertThat(variantFile.contentType()).isEqualTo("video/mp4");
        assertThat(variantFile.content()).isEqualTo(variant.content());
    }

    /** The text body of a read; playlists are plain text. */
    private static String text(MediaClient.DownloadedImage file) {
        return new String(file.content(), StandardCharsets.UTF_8);
    }

    private MediaClient.UploadRequest videoRequest(MintedPermission permission, boolean async) {
        return videoRequest(permission, List.of("preview"), async);
    }

    private MediaClient.UploadRequest videoRequest(
            MintedPermission permission,
            List<String> eagerTransformations,
            boolean async
    ) {
        return new MediaClient.UploadRequest(
                permission.token(), "mp4", "video/mp4", null, eagerTransformations, "video-original", async);
    }

    /** A one-use public permission for one MP4 with the given eager transformations. */
    private MintedPermission videoPermission(long expiresInSeconds, List<String> transformations) {
        var issued = adminClient.createUploadPermission(new MediaAdminClient.NewUploadPermission(
                "mp4", "video/mp4", null, transformations, "video-original",
                UploadVisibility.PUBLIC, expiresInSeconds, 1));
        return new MintedPermission(issued.permission(), issued.uploadId());
    }

    /** A one-use public permission for one MP4 with the {@code preview} eager transformation. */
    private MintedPermission videoPermission(long expiresInSeconds) {
        return videoPermission(expiresInSeconds, List.of("preview"));
    }

    /** Registers the video transformation the journeys use: a fast H.264 MP4. */
    private void registerVideoTransformation() {
        registerVideoOriginalTransformation();
        adminClient.registerTransformation("preview", new VideoTransformationSpec(
                VideoEncoding.Mp4.builder()
                        .video(VideoEncoding.VideoSettings.builder()
                                .codec(VideoEncoding.VideoCodec.H264)
                                .preset(VideoEncoding.VideoEncodingPreset.veryfast)
                                .constantRateFactor(30)
                                .build())
                        .audio(VideoEncoding.AudioSettings.aac())
                        .build()));
    }

    /** The incoming result that replaces the uploaded original with a sanitized MP4. */
    private void registerVideoOriginalTransformation() {
        adminClient.registerTransformation("video-original", new VideoTransformationSpec(
                VideoEncoding.Mp4.builder()
                        .video(VideoEncoding.VideoSettings.builder()
                                .codec(VideoEncoding.VideoCodec.H264)
                                .preset(VideoEncoding.VideoEncodingPreset.veryfast)
                                .constantRateFactor(30)
                                .build())
                        .audio(VideoEncoding.AudioSettings.aac())
                        .build()));
    }

    /** Registers the HLS transformation the journeys use: one H.264 track in two-second segments. */
    private void registerHlsTransformation() {
        registerVideoOriginalTransformation();
        adminClient.registerTransformation("hls", new VideoTransformationSpec(
                VideoEncoding.Hls.builder()
                        .video(VideoEncoding.VideoSettings.builder()
                                .codec(VideoEncoding.VideoCodec.H264)
                                .preset(VideoEncoding.VideoEncodingPreset.veryfast)
                                .constantRateFactor(30)
                                .frameRate(30)
                                .build())
                        .audio(VideoEncoding.AudioSettings.aac())
                        .segmentSeconds(2)
                        .tracks(List.of(VideoEncoding.Hls.HlsTrack.builder()
                                .name("single")
                                .videoBitrate(300_000)
                                .build()))
                        .build()));
    }

    private byte[] videoBytes() throws IOException {
        return new ClassPathResource("video.mp4").getContentAsByteArray();
    }

    private MediaClient.UploadRequest request(MintedPermission permission, boolean async) {
        return new MediaClient.UploadRequest(
                permission.token(), "jpg", null, null, List.of("profile"), "optimize", async);
    }

    private static MediaClient.UploadRequest publicRequest(boolean async) {
        return new MediaClient.UploadRequest(
                null, "jpg", null, null, List.of("profile"), "optimize", async);
    }

    /**
     * Mints a one-use permission for the uploads of the journeys: the jpg extension, the
     * {@code profile} variant, and the {@code optimize} incoming transformation. The visibility is
     * chosen by the journey: public reads need no credential, private reads are closed without one.
     * The issued upload id is the identity of the upload the permission authorizes.
     */
    private MintedPermission permission(long expiresInSeconds, UploadVisibility visibility) {
        var issued = adminClient.createUploadPermission(new MediaAdminClient.NewUploadPermission(
                "jpg", null, null, List.of("profile"), "optimize",
                visibility, expiresInSeconds, 1));
        return new MintedPermission(issued.permission(), issued.uploadId());
    }

    /** A one-use permission for a public upload. */
    private MintedPermission permission(long expiresInSeconds) {
        return permission(expiresInSeconds, UploadVisibility.PUBLIC);
    }

    /** A one-use public image permission whose terminal outcome is reported to the webhook. */
    private MintedPermission webhookPermission(long expiresInSeconds) {
        var issued = adminClient.createUploadPermission(new MediaAdminClient.NewUploadPermission(
                "jpg", null, null, List.of("profile"), "optimize",
                UploadVisibility.PUBLIC, expiresInSeconds, 1, true));
        return new MintedPermission(issued.permission(), issued.uploadId());
    }

    /** A one-use public video permission whose terminal outcome is reported to the webhook. */
    private MintedPermission videoWebhookPermission(long expiresInSeconds) {
        var issued = adminClient.createUploadPermission(new MediaAdminClient.NewUploadPermission(
                "mp4", "video/mp4", null, List.of("preview"), "video-original",
                UploadVisibility.PUBLIC, expiresInSeconds, 1, true));
        return new MintedPermission(issued.permission(), issued.uploadId());
    }

    /** Waits until the stub social endpoint received the outcome webhook for the upload id. */
    private static void awaitOutcome(UploadId uploadId, String outcome, Duration timeout) {
        awaitUntil(() -> WEBHOOK_BODIES.stream().anyMatch(body ->
                        body.contains("\"uploadId\":\"" + uploadId.value() + "\"")
                                && body.contains("\"outcome\":\"" + outcome + "\"")),
                timeout,
                () -> "no " + outcome + " webhook arrived for upload " + uploadId.value()
                        + " within " + timeout + "; seen: " + WEBHOOK_BODIES);
    }

    /** The claims a test-signed permission token carries for the given upload id. */
    private static UploadPermission claims(UploadId uploadId) {
        return new UploadPermission(
                uploadId, "jpg", null, null, List.of("profile"), "optimize",
                UploadVisibility.PUBLIC, Instant.now().plusSeconds(600), 1, false);
    }

    /** Asserts that the permission enforcement rejected the upload with 403. */
    private static void assertForbidden(ThrowingCallable upload) {
        assertThatThrownBy(upload)
                .isInstanceOfSatisfying(RestClientResponseException.class,
                        failure -> assertThat(failure.getStatusCode().value()).isEqualTo(403));
    }

    private void registerTransformations() {
        adminClient.registerTransformation("optimize",
                new ImageTransformationSpec(null, null, null, new ImageEncoding.Webp(50)));
        adminClient.registerTransformation("profile",
                new ImageTransformationSpec(
                        null,
                        null,
                        new AspectRatio(1, 1, AspectRatio.Mode.FILL),
                        new ImageEncoding.Jpeg(80)));
    }

    private byte[] imageBytes() throws IOException {
        return new ClassPathResource("image.jpg").getContentAsByteArray();
    }

    /** The administrative status of the upload id; PENDING is used before the upload is finalized. */
    private String status(UploadId uploadId) {
        try {
            return adminClient.uploadStatus(uploadId).status();
        } catch (RuntimeException e) {
            return "PENDING";
        }
    }

    private static void awaitUntil(BooleanSupplier condition, Duration timeout, Supplier<String> message) {
        var deadline = Instant.now().plus(timeout);
        while (Instant.now().isBefore(deadline)) {
            if (condition.getAsBoolean())
                return;
            try {
                Thread.sleep(500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("interrupted while waiting", e);
            }
        }
        throw new AssertionError(message.get());
    }

    /** A Minio client for the compose stack's object storage (the fixed host port 9000). */
    private static MinioClient minio() {
        return MinioClient.builder()
                .endpoint("http://localhost:9000")
                .credentials("minioadmin", "minioadmin")
                .build();
    }

    /** The object keys of a bucket, recursively. */
    private static List<String> listKeys(MinioClient client, String bucket) throws Exception {
        var keys = new ArrayList<String>();
        for (var result : client.listObjects(ListObjectsArgs.builder().bucket(bucket).recursive(true).build()))
            keys.add(result.get().objectName());
        return keys;
    }

    /** The tags of an object; an untagged object answers an empty map. */
    private static Map<String, String> tagsOf(MinioClient client, String bucket, String key) throws Exception {
        try {
            return client.getObjectTags(
                    GetObjectTagsArgs.builder().bucket(bucket).object(key).build()).get();
        } catch (ErrorResponseException e) {
            if ("NoSuchTagSet".equals(e.errorResponse().code()))
                return Map.of();
            throw e;
        }
    }

    /** A minted upload permission: the raw token and the upload id its claims authorize. */
    private record MintedPermission(String token, UploadId uploadId) {
    }
}
