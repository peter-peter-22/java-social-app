package com.example.media.client;

import com.example.media.contract.upload.UploadId;
import com.example.media.json.MediaJson;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.RequestMatcher;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

/**
 * The web facade speaks the client endpoints over HTTP: the upload is a multipart request with a
 * JSON body part and a file part, the reads stream stored files back, and the status endpoint
 * reports the attempt state. Error answers propagate to the caller.
 */
class MediaClientTest {

    private final RestClient.Builder restClientBuilder = RestClient.builder();
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(restClientBuilder).build();
    private final MediaClient client = new MediaClient(restClientBuilder, "http://api.test");

    private static final JsonMapper JSON = MediaJson.create();
    private static final UUID DOCUMENT_UUID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID COVER_UUID = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID CLIP_UUID = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private static final UUID MISSING_UUID = UUID.fromString("44444444-4444-4444-4444-444444444444");
    private static final UploadId DOCUMENT_ID = new UploadId(DOCUMENT_UUID);
    private static final UploadId COVER_ID = new UploadId(COVER_UUID);
    private static final UploadId CLIP_ID = new UploadId(CLIP_UUID);
    private static final UploadId MISSING_ID = new UploadId(MISSING_UUID);

    @Test
    void uploadsARawFile() {
        server.expect(requestTo("http://api.test/api/upload/raw"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(multipart("""
                        {
                          "permission": null,
                          "extension": "pdf",
                          "desiredContentType": "application/pdf",
                          "desiredBytes": 3,
                          "eagerTransformations": null,
                          "incomingTransformation": null,
                          "async": null
                        }
                        """, "document.pdf", "application/pdf"))
                .andRespond(withSuccess("""
                        {
                          "uploadId": "11111111-1111-1111-1111-111111111111",
                          "createdAt": "2026-01-01T00:00:00Z",
                          "async": false,
                          "version": "123"
                        }
                        """, MediaType.APPLICATION_JSON));

        var result = client.uploadRaw(new MediaClient.UploadRequest(null, "pdf", "application/pdf",
                3, null, null, null), new byte[]{1, 2, 3}, "document.pdf", "application/pdf");

        var expected = new MediaClient.UploadResult(
                DOCUMENT_ID, Instant.parse("2026-01-01T00:00:00Z"), false, "123");
        assertThat(result).usingRecursiveComparison().isEqualTo(expected);
        server.verify();
    }

    @Test
    void readsPublicAndPrivateRawOriginals() {
        server.expect(requestTo("http://api.test/api/get/raw/11111111-1111-1111-1111-111111111111/123.pdf"))
                .andRespond(withSuccess(new byte[]{1, 2, 3}, MediaType.APPLICATION_PDF)
                        .header("Content-Disposition", "inline; filename=\"original.pdf\""));
        server.expect(requestTo("http://api.test/api/get/raw/11111111-1111-1111-1111-111111111111/123.pdf?e=1790000000&s=sig&k=k1"))
                .andRespond(withSuccess(new byte[]{1, 2, 3}, MediaType.APPLICATION_PDF));
        var file = client.readRawOriginal(DOCUMENT_ID, "pdf", "123");
        assertThat(file.content()).containsExactly(1, 2, 3);
        assertThat(file.contentType()).isEqualTo("application/pdf");
        assertThat(file.fileName()).isEqualTo("original.pdf");
        assertThat(client.readRawOriginal(DOCUMENT_ID, "pdf", "123",
                new MediaClient.DownloadCredential(1790000000L, "sig", "k1")).content()).containsExactly(1, 2, 3);
        server.verify();
    }

    @Test
    void uploadsAnImage() {
        server.expect(requestTo("http://api.test/api/upload/image"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(multipart("""
                        {
                          "permission": "up1_token",
                          "extension": "jpg",
                          "desiredContentType": null,
                          "desiredBytes": null,
                          "eagerTransformations": ["profile"],
                          "incomingTransformation": "optimize",
                          "async": true
                        }
                        """, "image.jpg", "image/jpeg"))
                .andRespond(withSuccess("""
                        {
                          "uploadId": "22222222-2222-2222-2222-222222222222",
                          "createdAt": "2026-01-01T00:00:00Z",
                          "async": true,
                          "version": null
                        }
                        """, MediaType.APPLICATION_JSON));

        var result = client.uploadImage(
                new MediaClient.UploadRequest(
                        "up1_token", "jpg", null, null, List.of("profile"), "optimize", true),
                new byte[]{1, 2, 3}, "image.jpg", "image/jpeg");

        var expected = new MediaClient.UploadResult(
                COVER_ID, Instant.parse("2026-01-01T00:00:00Z"), true, null);
        assertThat(result).usingRecursiveComparison().isEqualTo(expected);
        server.verify();
    }

    /** The video upload uses the same multipart contract on its own endpoint. */
    @Test
    void uploadsAVideo() {
        server.expect(requestTo("http://api.test/api/upload/video"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(multipart("""
                        {
                          "permission": null,
                          "extension": "mp4",
                          "desiredContentType": "video/mp4",
                          "desiredBytes": 3,
                          "eagerTransformations": ["preview"],
                          "incomingTransformation": null,
                          "async": false
                        }
                        """, "clip.mp4", "video/mp4"))
                .andRespond(withSuccess("""
                        {
                          "uploadId": "33333333-3333-3333-3333-333333333333",
                          "createdAt": "2026-01-01T00:00:00Z",
                          "async": false,
                          "version": "1"
                        }
                        """, MediaType.APPLICATION_JSON));

        var result = client.uploadVideo(
                new MediaClient.UploadRequest(
                        null, "mp4", "video/mp4", 3, List.of("preview"), null, false),
                new byte[]{1, 2, 3}, "clip.mp4", "video/mp4");

        var expected = new MediaClient.UploadResult(
                CLIP_ID, Instant.parse("2026-01-01T00:00:00Z"), false, "1");
        assertThat(result).usingRecursiveComparison().isEqualTo(expected);
        server.verify();
    }

    /** The video reads address the video URL space and stream the stored file back. */
    @Test
    void readsAVideoOriginalAndVariant() {
        server.expect(requestTo("http://api.test/api/get/video/33333333-3333-3333-3333-333333333333/1.mp4"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(new byte[]{5}, MediaType.parseMediaType("video/mp4"))
                        .header("Content-Disposition", "inline; filename=\"result.mp4\""));
        server.expect(requestTo("http://api.test/api/get/video/33333333-3333-3333-3333-333333333333/preview/1.mp4"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(new byte[]{6}, MediaType.parseMediaType("video/mp4")));

        var original = client.readVideo(CLIP_ID, "mp4", "1");
        assertThat(original.contentType()).isEqualTo("video/mp4");
        assertThat(original.fileName()).isEqualTo("result.mp4");

        assertThat(client.readVideoVariant(CLIP_ID, "preview", "mp4", "1").content()).isEqualTo(new byte[]{6});
        server.verify();
    }

    @Test
    void readsTheOriginal() {
        server.expect(requestTo("http://api.test/api/get/image/22222222-2222-2222-2222-222222222222/123.jpg"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(new byte[]{9, 9}, MediaType.parseMediaType("image/webp"))
                        .header("Content-Disposition", "inline; filename=\"cover.jpg\""));

        var image = client.readOriginal(COVER_ID, "jpg", "123");

        assertThat(image.contentType()).isEqualTo("image/webp");
        assertThat(image.fileName()).isEqualTo("cover.jpg");
        assertThat(image.content()).isEqualTo(new byte[]{9, 9});
        server.verify();
    }

    @Test
    void readsTheVariant() {
        server.expect(requestTo("http://api.test/api/get/image/22222222-2222-2222-2222-222222222222/profile/123.webp"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(new byte[]{7}, MediaType.parseMediaType("image/webp")));

        var image = client.readVariant(COVER_ID, "profile", "webp", "123");

        assertThat(image.contentType()).isEqualTo("image/webp");
        assertThat(image.content()).isEqualTo(new byte[]{7});
        server.verify();
    }

    /** A variant object is addressed by its path relative to the variant, extension included. */
    @Test
    void readsAVariantFileByItsRelativePath() {
        server.expect(requestTo("http://api.test/api/get/image/22222222-2222-2222-2222-222222222222/profile/123/default.jpg"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(new byte[]{8}, MediaType.parseMediaType("image/jpeg")));
        server.expect(requestTo("http://api.test/api/get/video/33333333-3333-3333-3333-333333333333/hls/123/var-1080p/index.m3u8"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(new byte[]{9},
                        MediaType.parseMediaType("application/vnd.apple.mpegurl")));

        assertThat(client.readVariantFile(COVER_ID, "profile", "123", "default.jpg").content())
                .isEqualTo(new byte[]{8});
        assertThat(client.readVideoVariantFile(CLIP_ID, "hls", "123", "var-1080p/index.m3u8").content())
                .isEqualTo(new byte[]{9});
        server.verify();
    }

    @Test
    void readsAPrivateOriginalWithAVersionAndCredential() {
        server.expect(requestTo("http://api.test/api/get/image/22222222-2222-2222-2222-222222222222/123.jpg?e=1790000000&s=sig&k=k1"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(new byte[]{9}, MediaType.parseMediaType("image/webp")));

        var image = client.readOriginal(COVER_ID, "jpg", "123",
                new MediaClient.DownloadCredential(1790000000L, "sig", "k1"));

        assertThat(image.content()).isEqualTo(new byte[]{9});
        server.verify();
    }

    @Test
    void readsAPrivateVariantWithAVersionAndCredential() {
        server.expect(requestTo("http://api.test/api/get/image/22222222-2222-2222-2222-222222222222/profile/123.jpg?e=1790000000&s=sig&k=k1"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(new byte[]{7}, MediaType.parseMediaType("image/jpeg")));

        var image = client.readVariant(COVER_ID, "profile", "jpg", "123",
                new MediaClient.DownloadCredential(1790000000L, "sig", "k1"));

        assertThat(image.content()).isEqualTo(new byte[]{7});
        server.verify();
    }

    @Test
    void aMissingUploadThrows() {
        server.expect(requestTo("http://api.test/api/get/image/44444444-4444-4444-4444-444444444444/123.jpg"))
                .andRespond(withStatus(HttpStatus.NOT_FOUND));

        assertThatThrownBy(() -> client.readOriginal(MISSING_ID, "jpg", "123"))
                .isInstanceOf(RestClientResponseException.class);
        server.verify();
    }

    /**
     * Matches the upload's two multipart parts: the JSON body semantically and the file part by its
     * name, file name, and content type. The multipart boundary is generated per request.
     */
    private static RequestMatcher multipart(String expectedJson, String fileName, String contentType) {
        return request -> {
            var body = ((MockClientHttpRequest) request).getBodyAsString();
            var bodyPart = body.indexOf("name=\"body\"");
            var jsonStart = body.indexOf("\r\n\r\n", bodyPart) + 4;
            var jsonEnd = body.indexOf("\r\n--", jsonStart);

            assertThat(bodyPart).as("multipart JSON body part").isNotNegative();
            assertThat(jsonEnd).as("end of the multipart JSON body part").isGreaterThan(jsonStart);
            assertThat(JSON.readTree(body.substring(jsonStart, jsonEnd)))
                    .as("multipart JSON body")
                    .isEqualTo(JSON.readTree(expectedJson));
            assertThat(body)
                    .contains("Content-Disposition: form-data; name=\"file\"; filename=\"%s\"".formatted(fileName))
                    .contains("Content-Type: " + contentType);
        };
    }
}
