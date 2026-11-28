package com.example.media.api;

import com.example.media.client.MediaAdminClient;
import com.example.media.client.MediaClient;
import com.example.media.contract.transformation.AspectRatio;
import com.example.media.contract.transformation.ImageEncoding;
import com.example.media.contract.transformation.ImageTransformationSpec;
import com.example.media.contract.transformation.VideoEncoding;
import com.example.media.contract.transformation.VideoTransformationSpec;
import com.example.media.contract.upload.UploadAttemptStatus;
import com.example.media.contract.upload.UploadVisibility;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.io.ClassPathResource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import javax.imageio.ImageIO;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The behavior lock of the media API. It boots the API in-process on a real port and drives the
 * complete stack over HTTP only — no in-process ports, no registry internals: the
 * {@link MediaComposeStack} starts the worker, the database, the object storage, RabbitMQ, and the
 * nginx edge that verifies the download tokens from the deployment compose file. The journeys:
 * register {@code optimize} and {@code profile} as the admin, mint an upload permission, upload an
 * image with an incoming and an eager transformation and read the results back (decoding the variant
 * to lock its dimensions), the same upload over the queue finalized by the worker, a corrupt source
 * marked failed, and a variant object read by its path relative to the variant (the image file and an
 * HLS master playlist, track playlist, and segment), the upload-permission enforcement (missing,
 * expired, exhausted, another key, mismatched constraints), the private-read download tokens (closed
 * without a token, one token opens the original and every variant, an expired, foreign-key, or
 * stale-version token is rejected, and a token signed with the previous key of a rotation still
 * opens), and the same reads through the nginx edge (public without a token, private with a valid
 * token, and a missing, incomplete, expired, tampered, foreign-key, or stale-version token
 * rejected). One command runs it:
 * {@code ./gradlew :media-api:integrationTest}.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.DEFINED_PORT)
@TestPropertySource(properties = {
        "minio.reconciliation.enabled=true",
        "media.admin-key=e2e-admin-key",
        "media.upload-permission.required=true",
        // The same signing keys the compose stack hands to the nginx edge, so both verify one token.
        // The test stack runs a rotation: the current key signs, the previous one still verifies.
        "media.download-token.secret=" + MediaComposeStack.DOWNLOAD_TOKEN_SECRET,
        "media.download-token.key-id=" + MediaComposeStack.DOWNLOAD_TOKEN_KEY_ID,
        "media.download-token.previous-secret=" + MediaComposeStack.PREVIOUS_DOWNLOAD_TOKEN_SECRET,
        "media.download-token.previous-key-id=" + MediaComposeStack.PREVIOUS_DOWNLOAD_TOKEN_KEY_ID,
        // Zero keeps the expiry journeys deterministic; the edge receives the same tolerance.
        "media.download-token.clock-skew=" + MediaComposeStack.DOWNLOAD_TOKEN_CLOCK_SKEW_SECONDS + "s"
})
public class EndToEndTest {

    static {
        // The stack must be up before the Spring context boots and runs the migrations.
        MediaComposeStack.start();
    }

    private static final String ADMIN_KEY = "e2e-admin-key";

    @LocalServerPort
    int port;

    MediaClient client;

    MediaAdminClient adminClient;

    /** The nginx edge of the compose stack; reads through it must pass the token check at the edge. */
    RestClient cdn;

    @BeforeEach
    void createClients() {
        var url = "http://localhost:" + port;
        client = new MediaClient(RestClient.builder(), url);
        adminClient = new MediaAdminClient(RestClient.builder(), url, ADMIN_KEY);
        cdn = RestClient.builder().baseUrl(MediaComposeStack.cdnBaseUrl()).build();
    }

    @Test
    void contextLoads() {
    }

    /** The eager and incoming transformations run blocking, so the upload is readable when the response arrives. */
    @Test
    void blockingUploadThenRead() throws Exception {
        registerTransformations();
        var uploadKey = "test" + UUID.randomUUID();

        var result = client.uploadImage(
                request(permission(uploadKey, 600), uploadKey, false), imageBytes(), "image.jpg", "image/jpeg");

        assertThat(result.uploadKey()).isEqualTo(uploadKey);
        assertThat(result.async()).isFalse();
        assertThat(result.createdAt()).isNotNull();
        // A blocking upload is finalized, so the response exposes its read cache version.
        assertThat(result.version()).isNotNull();

        assertReadable(uploadKey, versionOf(result));
    }

    /** The same upload over the queue: the API accepts it immediately and the worker finalizes it. */
    @Test
    void asyncUploadIsFinalizedByTheWorker() throws Exception {
        registerTransformations();
        var uploadKey = "test" + UUID.randomUUID();

        var result = client.uploadImage(
                request(permission(uploadKey, 600), uploadKey, true), imageBytes(), "image.jpg", "image/jpeg");

        assertThat(result.uploadKey()).isEqualTo(uploadKey);
        assertThat(result.async()).isTrue();
        // An async acceptance happens before the upload exists, so it exposes no version yet.
        assertThat(result.version()).isNull();

        awaitUntil(() -> status(uploadKey) == UploadAttemptStatus.SUCCESS, Duration.ofSeconds(60),
                () -> "the async attempt of " + uploadKey + " ended in " + status(uploadKey));

        // Once the attempt is successful, the status exposes the finalized upload's version.
        var version = client.uploadStatus(uploadKey).version();
        assertThat(version).isNotNull();

        assertReadable(uploadKey, Objects.requireNonNull(version));
    }

    // ---- Video ----

    /** The blocking video journey: the MP4 result is finalized when the response arrives. */
    @Test
    void blockingVideoUploadThenRead() throws Exception {
        registerVideoTransformation();
        var uploadKey = "video" + UUID.randomUUID();

        var result = client.uploadVideo(
                videoRequest(videoPermission(uploadKey, 600), uploadKey, false),
                videoBytes(), "video.mp4", "video/mp4");

        assertThat(result.uploadKey()).isEqualTo(uploadKey);
        assertThat(result.async()).isFalse();
        assertThat(result.version()).isNotNull();

        assertVideoReadable(uploadKey, versionOf(result));
    }

    /** The same video upload over the queue: the video worker finalizes it and calls back. */
    @Test
    void asyncVideoUploadIsFinalizedByTheWorker() throws Exception {
        registerVideoTransformation();
        var uploadKey = "video" + UUID.randomUUID();

        var result = client.uploadVideo(
                videoRequest(videoPermission(uploadKey, 600), uploadKey, true),
                videoBytes(), "video.mp4", "video/mp4");

        assertThat(result.async()).isTrue();
        assertThat(result.version()).isNull();

        // Encoding a video is slower than an image: give the worker a generous budget.
        awaitUntil(() -> status(uploadKey) == UploadAttemptStatus.SUCCESS, Duration.ofSeconds(180),
                () -> "the async video attempt of " + uploadKey + " ended in " + status(uploadKey));

        var version = client.uploadStatus(uploadKey).version();
        assertThat(version).isNotNull();
        assertVideoReadable(uploadKey, Objects.requireNonNull(version));
    }

    /** The video failure lock: a non-video source fails in the worker and the attempt is failed. */
    @Test
    void aCorruptVideoMarksTheAsyncAttemptFailed() {
        registerVideoTransformation();
        var uploadKey = "video" + UUID.randomUUID();

        var result = client.uploadVideo(
                videoRequest(videoPermission(uploadKey, 600), uploadKey, true),
                new byte[]{1, 2, 3}, "video.mp4", "video/mp4");

        assertThat(result.async()).isTrue();

        awaitUntil(() -> status(uploadKey) == UploadAttemptStatus.FAILED, Duration.ofSeconds(180),
                () -> "the corrupt video attempt of " + uploadKey + " ended in " + status(uploadKey));
    }

    /**
     * The HLS variant is a directory of objects. An HLS player resolves the track playlist and the
     * segments relative to the URL of the master playlist, so each object is read by its relative
     * path under the variant.
     */
    @Test
    void blockingHlsUploadReadsEveryObjectByItsRelativePath() throws Exception {
        registerHlsTransformation();
        var uploadKey = "video" + UUID.randomUUID();

        var result = client.uploadVideo(
                videoRequest(videoPermission(uploadKey, 600, List.of("hls")), uploadKey, List.of("hls"), false),
                videoBytes(), "video.mp4", "video/mp4");
        var version = versionOf(result);

        var master = client.readVideoVariantFile(uploadKey, "hls", version, "master.m3u8");
        assertThat(master.contentType()).isEqualTo("application/vnd.apple.mpegurl");
        assertThat(text(master)).contains("#EXTM3U").contains("var-single/index.m3u8");

        var playlist = client.readVideoVariantFile(uploadKey, "hls", version, "var-single/index.m3u8");
        assertThat(playlist.contentType()).isEqualTo("application/vnd.apple.mpegurl");
        assertThat(text(playlist)).contains("#EXTM3U").contains("#EXT-X-MAP");

        var segment = client.readVideoVariantFile(uploadKey, "hls", version, "var-single/segment-0.m4s");
        assertThat(segment.content()).isNotEmpty();
    }

    /** The failure lock: a non-image source fails in the worker and the attempt is marked failed. */
    @Test
    void aCorruptSourceMarksTheAsyncAttemptFailed() {
        registerTransformations();
        var uploadKey = "test" + UUID.randomUUID();

        var result = client.uploadImage(
                request(permission(uploadKey, 600), uploadKey, true), new byte[]{1, 2, 3}, "image.jpg", "text/plain");

        assertThat(result.async()).isTrue();

        awaitUntil(() -> status(uploadKey) == UploadAttemptStatus.FAILED, Duration.ofSeconds(90),
                () -> "the corrupt async attempt of " + uploadKey + " ended in " + status(uploadKey));
    }

    /** The enforcement lock: an upload without a permission is rejected before anything is written. */
    @Test
    void uploadingWithoutAPermissionIsForbidden() throws Exception {
        registerTransformations();
        var uploadKey = "test" + UUID.randomUUID();
        var content = imageBytes();

        assertForbidden(() -> client.uploadImage(
                request(null, uploadKey, false), content, "image.jpg", "image/jpeg"));
    }

    @Test
    void anExpiredPermissionIsForbidden() throws Exception {
        registerTransformations();
        var uploadKey = "test" + UUID.randomUUID();
        var permission = permission(uploadKey, 1);
        var content = imageBytes();

        // The permission lives one second: once it passes, the server clock rejects the token.
        Thread.sleep(1500);

        assertForbidden(() -> client.uploadImage(
                request(permission, uploadKey, false), content, "image.jpg", "image/jpeg"));
    }

    @Test
    void anExhaustedPermissionIsForbidden() throws Exception {
        registerTransformations();
        var uploadKey = "test" + UUID.randomUUID();
        var permission = permission(uploadKey, 600);
        var content = imageBytes();

        // The permission allows exactly one use: the first blocking upload spends and finalizes it.
        var accepted = client.uploadImage(request(permission, uploadKey, false), content, "image.jpg", "image/jpeg");
        assertThat(accepted.async()).isFalse();

        assertForbidden(() -> client.uploadImage(
                request(permission, uploadKey, false), content, "image.jpg", "image/jpeg"));
    }

    @Test
    void aPermissionForAnotherUploadKeyIsForbidden() throws Exception {
        registerTransformations();
        var uploadKey = "test" + UUID.randomUUID();
        var permission = permission("test" + UUID.randomUUID(), 600);
        var content = imageBytes();

        assertForbidden(() -> client.uploadImage(
                request(permission, uploadKey, false), content, "image.jpg", "image/jpeg"));
    }

    @Test
    void anUploadThatDoesNotMatchThePermissionIsForbidden() throws Exception {
        registerTransformations();
        var uploadKey = "test" + UUID.randomUUID();
        var content = imageBytes();
        // The permission allows the profile variant only; the request asks for another variant.
        var permission = permission(uploadKey, 600);
        var mismatched = new MediaClient.UploadRequest(
                permission, uploadKey, "jpg", null, null, List.of("profile", "optimize"), null, false);

        assertForbidden(() -> client.uploadImage(mismatched, content, "image.jpg", "image/jpeg"));
    }

    @Test
    void anUploadLargerThanThePermissionIsForbidden() throws Exception {
        registerTransformations();
        var uploadKey = "test" + UUID.randomUUID();
        var content = imageBytes();
        // One kibibyte is far below the fixture image.
        var permission = adminClient.createUploadPermission(new MediaAdminClient.NewUploadPermission(
                uploadKey, "jpg", null, 1024L, List.of("profile"), "optimize",
                UploadVisibility.PUBLIC, 600L, 1)).permission();

        assertForbidden(() -> client.uploadImage(
                request(permission, uploadKey, false), content, "image.jpg", "image/jpeg"));
    }

    // ---- Private reads and download tokens ----

    /** A private upload is closed without a download token and opens with a valid one. */
    @Test
    void privateReadsWithAndWithoutADownloadToken() throws Exception {
        registerTransformations();
        var uploadKey = "test" + UUID.randomUUID();
        var upload = uploadPrivateBlocking(uploadKey);

        // Without a token the private upload is closed.
        assertForbidden(() -> client.readOriginal(uploadKey, "jpg", versionOf(upload)));

        // With a valid token the original and the named variant both open.
        var token = downloadToken(uploadKey, 600);
        assertThat(client.readOriginal(uploadKey, "jpg", token.version(), credential(token)).content()).isNotEmpty();
        assertThat(client.readVariant(uploadKey, "profile", "jpg", token.version(), credential(token)).content())
                .isNotEmpty();
    }

    /** One download token grants the original and every variant of that upload version. */
    @Test
    void oneDownloadTokenReadsTheOriginalAndAllVariants() throws Exception {
        registerTransformations();
        var uploadKey = "test" + UUID.randomUUID();
        uploadPrivateBlocking(uploadKey);

        var token = downloadToken(uploadKey, 600);
        assertThat(client.readOriginal(uploadKey, "jpg", token.version(), credential(token)).content()).isNotEmpty();
        assertThat(client.readVariant(uploadKey, "profile", "jpg", token.version(), credential(token)).content())
                .isNotEmpty();
        assertThat(client.readVariantFile(uploadKey, "profile", token.version(), "default.jpg", credential(token))
                .content()).isNotEmpty();
    }

    @Test
    void anExpiredDownloadTokenIsForbidden() throws Exception {
        registerTransformations();
        var uploadKey = "test" + UUID.randomUUID();
        uploadPrivateBlocking(uploadKey);

        // The token lives one second: once it passes, the server clock rejects it.
        var token = downloadToken(uploadKey, 1);
        Thread.sleep(1500);

        assertForbidden(() -> client.readOriginal(uploadKey, "jpg", token.version(), credential(token)));
    }

    @Test
    void aDownloadTokenForAnotherKeyIsForbidden() throws Exception {
        registerTransformations();
        var keyA = "test" + UUID.randomUUID();
        var keyB = "test" + UUID.randomUUID();
        uploadPrivateBlocking(keyA);
        var uploadB = uploadPrivateBlocking(keyB);

        // The token is minted for key A; it must not open key B even with B's correct version.
        var token = downloadToken(keyA, 600);
        assertForbidden(() -> client.readOriginal(keyB, "jpg", versionOf(uploadB), credential(token)));
    }

    /** A token bound to one version cannot read another: the version is part of the signature. */
    @Test
    void aDownloadTokenForAnotherVersionIsForbidden() throws Exception {
        registerTransformations();
        var uploadKey = "test" + UUID.randomUUID();
        uploadPrivateBlocking(uploadKey);

        // The token is minted for the current version; presenting a stale version is rejected.
        var token = downloadToken(uploadKey, 600);
        assertForbidden(() -> client.readOriginal(uploadKey, "jpg", "999999999", credential(token)));
    }

    /**
     * The overlap of a key rotation keeps outstanding links alive: a token signed with the previous
     * key reads the upload through the API and through the edge after the current key changed.
     */
    @Test
    void aDownloadTokenSignedWithThePreviousKeyIsAccepted() throws Exception {
        registerTransformations();
        var uploadKey = "test" + UUID.randomUUID();
        var upload = uploadPrivateBlocking(uploadKey);

        var token = previousKeyToken(uploadKey, versionOf(upload), 600);

        assertThat(client.readOriginal(uploadKey, "jpg", token.version(), credential(token)).content())
                .isNotEmpty();
        assertThat(cdnContent("/cdn/%s/%s.jpg%s".formatted(uploadKey, token.version(), cdnQuery(token))))
                .isNotEmpty();
    }

    // ---- The nginx edge (download token verification) ----

    /** A public upload is readable through the edge without a token, as the original and its variant. */
    @Test
    void theCdnServesAPublicUploadWithoutAToken() throws Exception {
        registerTransformations();
        var uploadKey = "test" + UUID.randomUUID();
        var upload = uploadBlocking(uploadKey, UploadVisibility.PUBLIC);
        var version = versionOf(upload);

        assertThat(cdnContent("/cdn/%s/%s.jpg".formatted(uploadKey, version))).isNotEmpty();
        assertThat(cdnContent("/cdn/%s/profile/%s.jpg".formatted(uploadKey, version))).isNotEmpty();
    }

    /** The edge verifies the token and proxies the read; one token opens the original and the variant. */
    @Test
    void theCdnServesAPrivateUploadWithAValidToken() throws Exception {
        registerTransformations();
        var uploadKey = "test" + UUID.randomUUID();
        var upload = uploadBlocking(uploadKey, UploadVisibility.PRIVATE);

        var token = downloadToken(uploadKey, 600);
        assertThat(token.version()).isEqualTo(upload.version());
        assertThat(cdnContent("/cdn/%s/%s.jpg%s".formatted(uploadKey, token.version(), cdnQuery(token))))
                .isNotEmpty();
        assertThat(cdnContent("/cdn/%s/profile/%s.jpg%s".formatted(uploadKey, token.version(), cdnQuery(token))))
                .isNotEmpty();
    }

    /** The edge passes a token-less request through, and the API (the authority) closes the private read. */
    @Test
    void theCdnRejectsAPrivateReadWithoutAToken() throws Exception {
        registerTransformations();
        var uploadKey = "test" + UUID.randomUUID();
        var upload = uploadBlocking(uploadKey, UploadVisibility.PRIVATE);

        assertCdnForbidden("/cdn/%s/%s.jpg".formatted(uploadKey, versionOf(upload)));
    }

    @Test
    void theCdnRejectsAnIncompleteToken() throws Exception {
        registerTransformations();
        var uploadKey = "test" + UUID.randomUUID();
        var upload = uploadBlocking(uploadKey, UploadVisibility.PRIVATE);

        // A signature without the other parameters is never a token: the edge rejects it as partial.
        var token = downloadToken(uploadKey, 600);
        assertCdnForbidden("/cdn/%s/%s.jpg?s=%s".formatted(uploadKey, versionOf(upload), token.signature()));
    }

    @Test
    void theCdnRejectsAnExpiredToken() throws Exception {
        registerTransformations();
        var uploadKey = "test" + UUID.randomUUID();
        uploadBlocking(uploadKey, UploadVisibility.PRIVATE);

        // The token lives one second: once it passes, the edge clock rejects it.
        var token = downloadToken(uploadKey, 1);
        Thread.sleep(1500);

        assertCdnForbidden("/cdn/%s/%s.jpg%s".formatted(uploadKey, token.version(), cdnQuery(token)));
    }

    @Test
    void theCdnRejectsATamperedSignature() throws Exception {
        registerTransformations();
        var uploadKey = "test" + UUID.randomUUID();
        uploadBlocking(uploadKey, UploadVisibility.PRIVATE);

        var token = downloadToken(uploadKey, 600);
        var tampered = new MediaAdminClient.IssuedDownloadPermission(
                token.uploadKey(), token.version(), token.expiresAt(), token.expires(),
                tamper(token.signature()), token.keyId(), token.pathPrefix());
        assertCdnForbidden("/cdn/%s/%s.jpg%s".formatted(uploadKey, token.version(), cdnQuery(tampered)));
    }

    /** The signature covers the upload key, so a token for key A cannot read key B at the edge. */
    @Test
    void theCdnRejectsATokenForAnotherKey() throws Exception {
        registerTransformations();
        var keyA = "test" + UUID.randomUUID();
        var keyB = "test" + UUID.randomUUID();
        uploadBlocking(keyA, UploadVisibility.PRIVATE);
        uploadBlocking(keyB, UploadVisibility.PRIVATE);

        var token = downloadToken(keyA, 600);
        assertCdnForbidden("/cdn/%s/%s.jpg%s".formatted(keyB, token.version(), cdnQuery(token)));
    }

    /** The signature covers the version, so a token for one version cannot cover another at the edge. */
    @Test
    void theCdnRejectsATokenForAnotherVersion() throws Exception {
        registerTransformations();
        var uploadKey = "test" + UUID.randomUUID();
        uploadBlocking(uploadKey, UploadVisibility.PRIVATE);

        var token = downloadToken(uploadKey, 600);
        assertCdnForbidden("/cdn/%s/%s.jpg%s".formatted(uploadKey, "999999999", cdnQuery(token)));
    }

    /** Reads through the nginx edge and returns the body the API served through it. */
    private byte[] cdnContent(String path) {
        return cdn.get().uri(path).retrieve().toEntity(byte[].class).getBody();
    }

    /** Asserts that the edge (or the API behind it) rejected the CDN read with 403. */
    private void assertCdnForbidden(String path) {
        assertThatThrownBy(() -> cdn.get().uri(path).retrieve().toBodilessEntity())
                .isInstanceOfSatisfying(RestClientResponseException.class,
                        failure -> assertThat(failure.getStatusCode().value()).isEqualTo(403));
    }

    /** The {@code e}, {@code s}, {@code k} query string of an issued download token. */
    private static String cdnQuery(MediaAdminClient.IssuedDownloadPermission token) {
        return "?e=%d&s=%s&k=%s".formatted(token.expires(), token.signature(), token.keyId());
    }

    /** Flips the first base64url character: the signature stays well-formed but no longer matches. */
    private static String tamper(String signature) {
        var first = signature.charAt(0) == 'A' ? 'B' : 'A';
        return first + signature.substring(1);
    }

    /** Uploads an image blocking and returns its finalized result, which carries the cache version. */
    private MediaClient.UploadResult uploadBlocking(String uploadKey, UploadVisibility visibility) throws Exception {
        return client.uploadImage(
                request(permission(uploadKey, 600, visibility), uploadKey, false),
                imageBytes(), "image.jpg", "image/jpeg");
    }

    /** Uploads a private image blocking and returns its finalized result, which carries the cache version. */
    private MediaClient.UploadResult uploadPrivateBlocking(String uploadKey) throws Exception {
        return uploadBlocking(uploadKey, UploadVisibility.PRIVATE);
    }

    /**
     * The cache version of a finalized upload. A blocking upload and a successful status always
     * carry it; an async acceptance does not, so the journeys unwrap it at the point of use.
     */
    private static String versionOf(MediaClient.UploadResult upload) {
        return Objects.requireNonNull(upload.version(),
                "the upload is not finalized, so it carries no cache version");
    }

    /** Mints a download token for the upload's current version. */
    private MediaAdminClient.IssuedDownloadPermission downloadToken(String uploadKey, long expiresInSeconds) {
        return adminClient.createDownloadPermission(
                new MediaAdminClient.NewDownloadPermission(uploadKey, expiresInSeconds));
    }

    /**
     * A token signed with the previous key of the rotation, as it was issued before the key change:
     * the API signs only with the current key now, so the test computes the same HMAC itself.
     */
    private static MediaAdminClient.IssuedDownloadPermission previousKeyToken(
            String uploadKey, String version, long expiresInSeconds) {
        var expires = Instant.now().getEpochSecond() + expiresInSeconds;
        var canonical = "m1\nread\n" + MediaComposeStack.PREVIOUS_DOWNLOAD_TOKEN_KEY_ID + "\n"
                + uploadKey + "\n" + version + "\n" + expires;
        return new MediaAdminClient.IssuedDownloadPermission(
                uploadKey,
                version,
                Instant.ofEpochSecond(expires),
                expires,
                hmacBase64Url(MediaComposeStack.PREVIOUS_DOWNLOAD_TOKEN_SECRET, canonical),
                MediaComposeStack.PREVIOUS_DOWNLOAD_TOKEN_KEY_ID,
                "/cdn/" + uploadKey);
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
    private void assertReadable(String uploadKey, String version) throws IOException {
        var original = client.readOriginal(uploadKey, "jpg", version);
        assertThat(original.contentType()).isEqualTo("image/webp");
        assertThat(original.content()).isNotEmpty();

        var variant = client.readVariant(uploadKey, "profile", "jpg", version);
        assertThat(variant.contentType()).isEqualTo("image/jpeg");
        var decoded = ImageIO.read(new ByteArrayInputStream(variant.content()));
        assertThat(decoded).isNotNull();
        // the profile transformation fills a 1:1 aspect ratio: the variant must be square
        assertThat(decoded.getWidth()).isEqualTo(decoded.getHeight());

        // The variant's only object is also readable by its path relative to the variant.
        var variantFile = client.readVariantFile(uploadKey, "profile", version, "default.jpg");
        assertThat(variantFile.contentType()).isEqualTo("image/jpeg");
        assertThat(variantFile.content()).isEqualTo(variant.content());
    }

    /** The video upload is an MP4 that is readable as the original and as the preview variant. */
    private void assertVideoReadable(String uploadKey, String version) {
        var original = client.readVideo(uploadKey, "mp4", version);
        assertThat(original.contentType()).isEqualTo("video/mp4");
        assertThat(original.content()).isNotEmpty();

        var variant = client.readVideoVariant(uploadKey, "preview", "mp4", version);
        assertThat(variant.contentType()).isEqualTo("video/mp4");
        assertThat(variant.content()).isNotEmpty();

        // The MP4 variant's only object is also readable by its path relative to the variant.
        var variantFile = client.readVideoVariantFile(uploadKey, "preview", version, "result.mp4");
        assertThat(variantFile.contentType()).isEqualTo("video/mp4");
        assertThat(variantFile.content()).isEqualTo(variant.content());
    }

    /** The text body of a read; playlists are plain text. */
    private static String text(MediaClient.DownloadedImage file) {
        return new String(file.content(), StandardCharsets.UTF_8);
    }

    private MediaClient.UploadRequest videoRequest(String permission, String uploadKey, boolean async) {
        return videoRequest(permission, uploadKey, List.of("preview"), async);
    }

    private MediaClient.UploadRequest videoRequest(
            String permission,
            String uploadKey,
            List<String> eagerTransformations,
            boolean async
    ) {
        return new MediaClient.UploadRequest(
                permission, uploadKey, "mp4", "video/mp4", null, eagerTransformations, null, async);
    }

    /** A one-use public permission for one MP4 with the given eager transformations. */
    private String videoPermission(String uploadKey, long expiresInSeconds, List<String> transformations) {
        return adminClient.createUploadPermission(new MediaAdminClient.NewUploadPermission(
                uploadKey, "mp4", "video/mp4", null, transformations, null,
                UploadVisibility.PUBLIC, expiresInSeconds, 1)).permission();
    }

    /** A one-use public permission for one MP4 with the {@code preview} eager transformation. */
    private String videoPermission(String uploadKey, long expiresInSeconds) {
        return videoPermission(uploadKey, expiresInSeconds, List.of("preview"));
    }

    /** Registers the video transformation the journeys use: a fast H.264 MP4. */
    private void registerVideoTransformation() {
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

    /** Registers the HLS transformation the journeys use: one H.264 track in two-second segments. */
    private void registerHlsTransformation() {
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

    private MediaClient.UploadRequest request(String permission, String uploadKey, boolean async) {
        return new MediaClient.UploadRequest(
                permission, uploadKey, "jpg", null, null, List.of("profile"), "optimize", async);
    }

    /**
     * Mints a one-use permission for the uploads of the journeys: the jpg extension, the
     * {@code profile} variant, and the {@code optimize} incoming transformation. The visibility is
     * chosen by the journey: public reads need no credential, private reads are closed without one.
     */
    private String permission(String uploadKey, long expiresInSeconds, UploadVisibility visibility) {
        return adminClient.createUploadPermission(new MediaAdminClient.NewUploadPermission(
                uploadKey, "jpg", null, null, List.of("profile"), "optimize",
                visibility, expiresInSeconds, 1)).permission();
    }

    /** A one-use permission for a public upload. */
    private String permission(String uploadKey, long expiresInSeconds) {
        return permission(uploadKey, expiresInSeconds, UploadVisibility.PUBLIC);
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

    /** The status of the key's active attempt; null while the attempt is not visible yet. */
    private UploadAttemptStatus status(String uploadKey) {
        try {
            return client.uploadStatus(uploadKey).status();
        } catch (RuntimeException e) {
            return null;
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
}
