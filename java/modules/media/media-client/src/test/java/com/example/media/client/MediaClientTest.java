package com.example.media.client;

import com.example.media.contract.upload.UploadAttemptStatus;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsString;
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

    @Test
    void uploadsARawFile() {
        server.expect(requestTo("http://api.test/api/upload/raw"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().string(allOf(containsString("\"desiredBytes\":3"),
                        containsString("\"desiredContentType\":\"application/pdf\""),
                        containsString("filename=\"document.pdf\""), containsString("Content-Type: application/pdf"))))
                .andRespond(withSuccess(
                        "{\"uploadKey\":\"document\",\"createdAt\":\"2026-01-01T00:00:00Z\",\"async\":false,\"version\":\"123\"}",
                        MediaType.APPLICATION_JSON));
        var result = client.uploadRaw(new MediaClient.UploadRequest(null, "document", "pdf", "application/pdf",
                3, null, null, null), new byte[]{1, 2, 3}, "document.pdf", "application/pdf");
        assertThat(result.async()).isFalse();
        assertThat(result.version()).isEqualTo("123");
        server.verify();
    }

    @Test
    void readsPublicAndPrivateRawOriginals() {
        server.expect(requestTo("http://api.test/api/get/raw/document/123.pdf"))
                .andRespond(withSuccess(new byte[]{1, 2, 3}, MediaType.APPLICATION_PDF)
                        .header("Content-Disposition", "inline; filename=\"original.pdf\""));
        server.expect(requestTo("http://api.test/api/get/raw/document/123.pdf?e=1790000000&s=sig&k=k1"))
                .andRespond(withSuccess(new byte[]{1, 2, 3}, MediaType.APPLICATION_PDF));
        var file = client.readRawOriginal("document", "pdf", "123");
        assertThat(file.content()).containsExactly(1, 2, 3);
        assertThat(file.contentType()).isEqualTo("application/pdf");
        assertThat(file.fileName()).isEqualTo("original.pdf");
        assertThat(client.readRawOriginal("document", "pdf", "123",
                new MediaClient.DownloadCredential(1790000000L, "sig", "k1")).content()).containsExactly(1, 2, 3);
        server.verify();
    }

    @Test
    void uploadsAnImage() {
        server.expect(requestTo("http://api.test/api/upload/image"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().string(allOf(
                        containsString("name=\"body\""),
                        containsString("\"permission\":\"up1_token\""),
                        containsString("\"uploadKey\":\"cover\""),
                        containsString("\"async\":true"),
                        containsString("name=\"file\""),
                        containsString("filename=\"image.jpg\""))))
                .andRespond(withSuccess(
                        "{\"uploadKey\":\"cover\",\"createdAt\":\"2026-01-01T00:00:00Z\",\"async\":true}",
                        MediaType.APPLICATION_JSON));

        var result = client.uploadImage(
                new MediaClient.UploadRequest(
                        "up1_token", "cover", "jpg", null, null, List.of("profile"), "optimize", true),
                new byte[]{1, 2, 3}, "image.jpg", "image/jpeg");

        assertThat(result.uploadKey()).isEqualTo("cover");
        assertThat(result.createdAt()).isEqualTo(Instant.parse("2026-01-01T00:00:00Z"));
        assertThat(result.async()).isTrue();
        server.verify();
    }

    /** The video upload uses the same multipart contract on its own endpoint. */
    @Test
    void uploadsAVideo() {
        server.expect(requestTo("http://api.test/api/upload/video"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().string(allOf(
                        containsString("name=\"body\""),
                        containsString("\"uploadKey\":\"clip\""),
                        containsString("\"extension\":\"mp4\""),
                        containsString("name=\"file\""),
                        containsString("filename=\"clip.mp4\""))))
                .andRespond(withSuccess(
                        "{\"uploadKey\":\"clip\",\"createdAt\":\"2026-01-01T00:00:00Z\",\"async\":false,\"version\":\"1\"}",
                        MediaType.APPLICATION_JSON));

        var result = client.uploadVideo(
                new MediaClient.UploadRequest(
                        null, "clip", "mp4", "video/mp4", 3, List.of("preview"), null, false),
                new byte[]{1, 2, 3}, "clip.mp4", "video/mp4");

        assertThat(result.uploadKey()).isEqualTo("clip");
        assertThat(result.async()).isFalse();
        assertThat(result.version()).isEqualTo("1");
        server.verify();
    }

    /** The video reads address the video URL space and stream the stored file back. */
    @Test
    void readsAVideoOriginalAndVariant() {
        server.expect(requestTo("http://api.test/api/get/video/clip/1.mp4"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(new byte[]{5}, MediaType.parseMediaType("video/mp4"))
                        .header("Content-Disposition", "inline; filename=\"result.mp4\""));
        server.expect(requestTo("http://api.test/api/get/video/clip/preview/1.mp4"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(new byte[]{6}, MediaType.parseMediaType("video/mp4")));

        var original = client.readVideo("clip", "mp4", "1");
        assertThat(original.contentType()).isEqualTo("video/mp4");
        assertThat(original.fileName()).isEqualTo("result.mp4");

        assertThat(client.readVideoVariant("clip", "preview", "mp4", "1").content()).isEqualTo(new byte[]{6});
        server.verify();
    }

    @Test
    void readsTheOriginal() {
        server.expect(requestTo("http://api.test/api/get/image/cover/123.jpg"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(new byte[]{9, 9}, MediaType.parseMediaType("image/webp"))
                        .header("Content-Disposition", "inline; filename=\"cover.jpg\""));

        var image = client.readOriginal("cover", "jpg", "123");

        assertThat(image.contentType()).isEqualTo("image/webp");
        assertThat(image.fileName()).isEqualTo("cover.jpg");
        assertThat(image.content()).isEqualTo(new byte[]{9, 9});
        server.verify();
    }

    @Test
    void readsTheVariant() {
        server.expect(requestTo("http://api.test/api/get/image/cover/profile/123.webp"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(new byte[]{7}, MediaType.parseMediaType("image/webp")));

        var image = client.readVariant("cover", "profile", "webp", "123");

        assertThat(image.contentType()).isEqualTo("image/webp");
        assertThat(image.content()).isEqualTo(new byte[]{7});
        server.verify();
    }

    /** A variant object is addressed by its path relative to the variant, extension included. */
    @Test
    void readsAVariantFileByItsRelativePath() {
        server.expect(requestTo("http://api.test/api/get/image/cover/profile/123/default.jpg"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(new byte[]{8}, MediaType.parseMediaType("image/jpeg")));
        server.expect(requestTo("http://api.test/api/get/video/clip/hls/123/var-1080p/index.m3u8"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(new byte[]{9},
                        MediaType.parseMediaType("application/vnd.apple.mpegurl")));

        assertThat(client.readVariantFile("cover", "profile", "123", "default.jpg").content())
                .isEqualTo(new byte[]{8});
        assertThat(client.readVideoVariantFile("clip", "hls", "123", "var-1080p/index.m3u8").content())
                .isEqualTo(new byte[]{9});
        server.verify();
    }

    @Test
    void readsTheUploadStatus() {
        server.expect(requestTo("http://api.test/api/upload/status/cover"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(
                        "{\"uploadKey\":\"cover\",\"status\":\"SUCCESS\",\"version\":\"123\"}",
                        MediaType.APPLICATION_JSON));

        var status = client.uploadStatus("cover");

        assertThat(status.uploadKey()).isEqualTo("cover");
        assertThat(status.status()).isEqualTo(UploadAttemptStatus.SUCCESS);
        assertThat(status.version()).isEqualTo("123");
        server.verify();
    }

    @Test
    void readsAPrivateOriginalWithAVersionAndCredential() {
        server.expect(requestTo("http://api.test/api/get/image/cover/123.jpg?e=1790000000&s=sig&k=k1"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(new byte[]{9}, MediaType.parseMediaType("image/webp")));

        var image = client.readOriginal("cover", "jpg", "123",
                new MediaClient.DownloadCredential(1790000000L, "sig", "k1"));

        assertThat(image.content()).isEqualTo(new byte[]{9});
        server.verify();
    }

    @Test
    void readsAPrivateVariantWithAVersionAndCredential() {
        server.expect(requestTo("http://api.test/api/get/image/cover/profile/123.jpg?e=1790000000&s=sig&k=k1"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(new byte[]{7}, MediaType.parseMediaType("image/jpeg")));

        var image = client.readVariant("cover", "profile", "jpg", "123",
                new MediaClient.DownloadCredential(1790000000L, "sig", "k1"));

        assertThat(image.content()).isEqualTo(new byte[]{7});
        server.verify();
    }

    @Test
    void aMissingUploadThrows() {
        server.expect(requestTo("http://api.test/api/get/image/missing/123.jpg"))
                .andRespond(withStatus(HttpStatus.NOT_FOUND));

        assertThatThrownBy(() -> client.readOriginal("missing", "jpg", "123"))
                .isInstanceOf(RestClientResponseException.class);
        server.verify();
    }
}
