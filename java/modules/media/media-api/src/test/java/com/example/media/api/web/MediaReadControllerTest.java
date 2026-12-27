package com.example.media.api.web;

import com.example.media.api.read.ReadCacheProperties;
import com.example.media.api.read.ReadOriginal;
import com.example.media.api.read.ReadVariant;
import com.example.media.api.read.StoredFile;
import com.example.media.api.read.VariantNotFoundException;
import com.example.media.api.security.DownloadCredential;
import com.example.media.api.upload.UploadNotFoundException;
import com.example.media.contract.upload.UploadId;
import com.example.media.contract.upload.UploadVisibility;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.io.ByteArrayInputStream;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The read endpoints only map HTTP: the path segments and the {@code e}/​{@code s}/​{@code k}
 * query parameters become the use case's request, and the stored file becomes a streamed response
 * with a cache header chosen by its visibility. The upload id and the upload version are path
 * segments, so a URL is immutable for one upload version. A missing upload or variant is 404, bad
 * input is 400, and an unexpected failure is 500.
 */
@WebMvcTest(MediaReadController.class)
@EnableConfigurationProperties(ReadCacheProperties.class)
class MediaReadControllerTest {

    private static final UUID UPLOAD_UUID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID OTHER_UUID = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UploadId UPLOAD_ID = new UploadId(UPLOAD_UUID);

    @Autowired
    MockMvc mockMvc;

    @MockitoBean
    ReadOriginal readOriginal;

    @MockitoBean
    ReadVariant readVariant;

    @ParameterizedTest
    @CsvSource({"zip, application/zip", "pdf, application/pdf", "txt, text/plain", "opaque, application/x-custom"})
    void readsRawBytesWithTheStoredContentType(String extension, String contentType) throws Exception {
        when(readOriginal.read(any(), any(), any())).thenReturn(new StoredFile(contentType, "original." + extension,
                new ByteArrayInputStream(new byte[]{1, 2, 3}), UploadVisibility.PUBLIC));
        mockMvc.perform(get("/api/get/raw/" + UPLOAD_UUID + "/123." + extension))
                .andExpect(status().isOk())
                .andExpect(content().contentType(contentType))
                .andExpect(content().bytes(new byte[]{1, 2, 3}))
                .andExpect(header().string("Cache-Control", "public, max-age=31536000, immutable"))
                .andExpect(header().string("Referrer-Policy", "no-referrer"));
        verify(readOriginal).read(UPLOAD_ID, "123", null);
    }

    @Test
    void rawReadPassesThePrivateDownloadCredential() throws Exception {
        when(readOriginal.read(any(), any(), any())).thenReturn(new StoredFile("application/pdf", "original.pdf",
                new ByteArrayInputStream(new byte[]{1}), UploadVisibility.PRIVATE));
        mockMvc.perform(get("/api/get/raw/" + UPLOAD_UUID + "/123.pdf?e=1790000000&s=sig&k=k1"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "private, max-age=300")); // TODO hard-coding the currently unstable cache age is will might cause problems
        verify(readOriginal).read(UPLOAD_ID, "123", new DownloadCredential(1790000000L, "sig", "k1"));
    }

    @ParameterizedTest
    @CsvSource({
            "index.m3u8, application/vnd.apple.mpegurl",
            "init_0.mp4, video/mp4",
            "segment-0.m4s, video/iso.segment",
            "unknown.bin, application/octet-stream"
    })
    void preservesEachHlsObjectsContentType(String fileName, String contentType) throws Exception {
        when(readVariant.readFile(any(), any(), any(), any(), any())).thenReturn(
                new StoredFile(contentType, fileName, new ByteArrayInputStream(new byte[3]),
                        UploadVisibility.PUBLIC));

        mockMvc.perform(get("/api/get/video/" + UPLOAD_UUID + "/hls/123/var-single/" + fileName))
                .andExpect(status().isOk())
                .andExpect(content().contentType(contentType))
                .andExpect(header().string("Content-Disposition", "inline; filename=\"" + fileName + "\""));

        verify(readVariant).readFile(UPLOAD_ID, "hls", "123", "var-single/" + fileName, null);
    }

    @Test
    void readsTheOriginalWithThePublicCacheHeader() throws Exception {
        when(readOriginal.read(any(), any(), any())).thenReturn(
                new StoredFile("image/webp", "original.webp", new ByteArrayInputStream(new byte[3]),
                        UploadVisibility.PUBLIC));

        mockMvc.perform(get("/api/get/image/" + UPLOAD_UUID + "/123.jpg"))
                .andExpect(status().isOk())
                .andExpect(content().contentType("image/webp"))
                .andExpect(header().string("Content-Disposition", "inline; filename=\"original.webp\""))
                .andExpect(header().string("Cache-Control", "public, max-age=31536000, immutable"))
                // A token-bearing read URL must not leak through a cross-origin referrer.
                .andExpect(header().string("Referrer-Policy", "no-referrer"));

        verify(readOriginal).read(UPLOAD_ID, "123", null);
    }

    /** The video URL space maps to the same read use cases; the content type is the asset's. */
    @Test
    void readsAVideoOriginalAndVariant() throws Exception {
        when(readOriginal.read(any(), any(), any())).thenReturn(
                new StoredFile("video/mp4", "result.mp4", new ByteArrayInputStream(new byte[3]),
                        UploadVisibility.PUBLIC));
        when(readVariant.read(any(), any(), any(), any())).thenReturn(
                new StoredFile("video/mp4", "preview.mp4", new ByteArrayInputStream(new byte[3]),
                        UploadVisibility.PUBLIC));

        mockMvc.perform(get("/api/get/video/" + UPLOAD_UUID + "/123.mp4"))
                .andExpect(status().isOk())
                .andExpect(content().contentType("video/mp4"))
                .andExpect(header().string("Content-Disposition", "inline; filename=\"result.mp4\""));

        mockMvc.perform(get("/api/get/video/" + UPLOAD_UUID + "/preview/123.mp4"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", "inline; filename=\"preview.mp4\""));
    }

    @Test
    void readsAPrivateOriginalWithThePrivateCacheHeader() throws Exception {
        when(readOriginal.read(any(), any(), any())).thenReturn(
                new StoredFile("image/webp", "original.webp", new ByteArrayInputStream(new byte[3]),
                        UploadVisibility.PRIVATE));

        mockMvc.perform(get("/api/get/image/" + UPLOAD_UUID + "/123.jpg?e=1790000000&s=sig&k=k1"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "private, max-age=300"));
    }

    @Test
    void mapsThePathAndQueryParametersToTheUseCaseRequest() throws Exception {
        when(readOriginal.read(any(), any(), any())).thenReturn(
                new StoredFile("image/webp", "original.webp", new ByteArrayInputStream(new byte[3]),
                        UploadVisibility.PRIVATE));

        mockMvc.perform(get("/api/get/image/" + UPLOAD_UUID + "/123.jpg?e=1790000000&s=sig&k=k1"))
                .andExpect(status().isOk());

        verify(readOriginal).read(UPLOAD_ID, "123",
                new DownloadCredential(1790000000L, "sig", "k1"));
    }

    @Test
    void readsTheVariant() throws Exception {
        when(readVariant.read(any(), any(), any(), any())).thenReturn(
                new StoredFile("image/webp", "profile.webp", new ByteArrayInputStream(new byte[3]),
                        UploadVisibility.PUBLIC));

        mockMvc.perform(get("/api/get/image/" + UPLOAD_UUID + "/profile/123.webp"))
                .andExpect(status().isOk())
                .andExpect(content().contentType("image/webp"))
                .andExpect(header().string("Content-Disposition", "inline; filename=\"profile.webp\""));

        verify(readVariant).read(UPLOAD_ID, "profile", "123", null);
    }

    /**
     * A variant object is read by its path relative to the variant. The extension is part of the
     * relative path, not a cosmetic suffix, so the nested path is passed through unchanged.
     */
    @Test
    void readsAVideoVariantFileByItsRelativePath() throws Exception {
        when(readVariant.readFile(any(), any(), any(), any(), any())).thenReturn(
                new StoredFile("application/vnd.apple.mpegurl", "index.m3u8",
                        new ByteArrayInputStream(new byte[3]), UploadVisibility.PUBLIC));

        mockMvc.perform(get("/api/get/video/" + UPLOAD_UUID + "/hls/123/var-1080p/index.m3u8"))
                .andExpect(status().isOk())
                .andExpect(content().contentType("application/vnd.apple.mpegurl"))
                .andExpect(header().string("Content-Disposition", "inline; filename=\"index.m3u8\""));

        verify(readVariant).readFile(
                UPLOAD_ID, "hls", "123", "var-1080p/index.m3u8", null);
    }

    /** The image URL space maps to the same use case and carries the download credential. */
    @Test
    void readsAnImageVariantFileByItsRelativePath() throws Exception {
        when(readVariant.readFile(any(), any(), any(), any(), any())).thenReturn(
                new StoredFile("image/jpeg", "default.jpg", new ByteArrayInputStream(new byte[3]),
                        UploadVisibility.PRIVATE));

        mockMvc.perform(get("/api/get/image/" + UPLOAD_UUID + "/profile/123/default.jpg?e=1790000000&s=sig&k=k1"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "private, max-age=300"));

        verify(readVariant).readFile(UPLOAD_ID, "profile", "123", "default.jpg",
                new DownloadCredential(1790000000L, "sig", "k1"));
    }

    /**
     * The version is the decimal cache version of the upload, so a path segment that is not numeric
     * (the old query-only shapes) does not map: it is 404 instead of being read as a version.
     */
    @Test
    void aReadWithoutAVersionPathSegmentIsNotFound() throws Exception {
        mockMvc.perform(get("/api/get/image/" + UPLOAD_UUID + ".jpg"))
                .andExpect(status().isNotFound());

        mockMvc.perform(get("/api/get/video/" + UPLOAD_UUID + ".mp4"))
                .andExpect(status().isNotFound());

        mockMvc.perform(get("/api/get/image/" + UPLOAD_UUID + "/profile.webp"))
                .andExpect(status().isNotFound());
    }

    @Test
    void missingUploadIsNotFound() throws Exception {
        when(readOriginal.read(any(), any(), any())).thenThrow(new UploadNotFoundException("missing"));

        mockMvc.perform(get("/api/get/image/" + OTHER_UUID + "/123.jpg"))
                .andExpect(status().isNotFound());
    }

    @Test
    void missingVariantIsNotFound() throws Exception {
        when(readVariant.read(any(), any(), any(), any())).thenThrow(new VariantNotFoundException("missing"));

        mockMvc.perform(get("/api/get/image/" + UPLOAD_UUID + "/profile1/123.webp"))
                .andExpect(status().isNotFound());
    }

    @Test
    void aMalformedUploadIdIsBadRequest() throws Exception {
        mockMvc.perform(get("/api/get/image/cover/123.jpg"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void unexpectedFailureIsServerError() throws Exception {
        when(readOriginal.read(any(), any(), any())).thenThrow(new RuntimeException("boom"));

        mockMvc.perform(get("/api/get/image/" + UPLOAD_UUID + "/123.jpg"))
                .andExpect(status().isInternalServerError());
    }
}
