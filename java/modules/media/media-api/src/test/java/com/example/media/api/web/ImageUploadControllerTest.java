package com.example.media.api.web;

import com.example.media.api.MediaJsonConfiguration;
import com.example.media.api.upload.StartImageUpload;
import com.example.media.api.upload.StartMediaUpload;
import com.example.media.api.upload.UploadNotFoundException;
import com.example.media.api.upload.UploadTooLargeException;
import com.example.media.contract.asset.Asset;
import com.example.media.contract.asset.AssetDeliveryProtocol;
import com.example.media.contract.asset.AssetId;
import com.example.media.contract.asset.AssetPlacement;
import com.example.media.contract.asset.AssetStatus;
import com.example.media.contract.upload.Upload;
import com.example.media.contract.upload.UploadId;
import com.example.media.contract.upload.UploadPermissionDeniedException;
import com.example.media.contract.upload.UploadPermissionExhaustedException;
import com.example.media.contract.upload.UploadPermissionExpiredException;
import com.example.media.contract.upload.UploadVisibility;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.Optional;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The upload endpoint only maps HTTP: the multipart parts become the use case's request and file,
 * and the use case outcomes become 200, 400, 403, and 500 answers. A missing upload is 404.
 */
@WebMvcTest(ImageUploadController.class)
@Import(MediaJsonConfiguration.class)
class ImageUploadControllerTest {

    private static final UUID UPLOAD_UUID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UploadId UPLOAD_ID = new UploadId(UPLOAD_UUID);

    @Autowired
    MockMvc mockMvc;

    @Autowired
    ObjectMapper objectMapper;

    @MockitoBean
    StartImageUpload startImageUpload;

    @MockitoBean
    com.example.media.contract.port.AssetStore assetStore;

    @Test
    void uploadsAnImage() throws Exception {
        var asset = new Asset(AssetId.generate(), new AssetPlacement("eu-west", "uploads"),
                AssetStatus.READY, AssetDeliveryProtocol.IMAGE, "image/webp", "original.webp", "webp",
                false, 3, List.of("original.webp"), null, null, Instant.parse("2026-01-01T00:00:00Z"));
        var upload = new Upload(UPLOAD_ID, "eu-west", asset.id(), UploadVisibility.PUBLIC,
                Instant.parse("2026-01-01T00:00:00Z"));
        when(assetStore.findAsset("eu-west", upload.assetId())).thenReturn(Optional.of(asset));
        when(startImageUpload.start(any(), any(), anyLong(), any())).thenReturn(
                new StartMediaUpload.StartResult(UPLOAD_ID, upload, null));

        mockMvc.perform(multipart("/api/upload/image")
                        .file(bodyPart(new UploadRequest(
                                "up1_token", "jpg", null, null, List.of("profile"), "optimize", null)))
                        .file(filePart()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.uploadId").value(UPLOAD_UUID.toString()))
                .andExpect(jsonPath("$.createdAt").value("2026-01-01T00:00:00Z"))
                .andExpect(jsonPath("$.async").value(false))
                .andExpect(jsonPath("$.version").value("1767225600000"));

        verify(startImageUpload).start(
                org.mockito.ArgumentMatchers.argThat(request -> request.permission().equals("up1_token")
                        && request.extension().equals("jpg")
                        && request.eagerTransformationNames().equals(List.of("profile"))
                        && request.incomingTransformationName().equals("optimize")
                        && request.async() == null),
                any(),
                eq(3L),
                eq("image/jpeg"));
    }

    @Test
    void queuesAnAsyncImageUpload() throws Exception {
        when(startImageUpload.start(any(), any(), anyLong(), any())).thenReturn(
                new StartMediaUpload.StartResult(UPLOAD_ID, null, Instant.parse("2026-01-01T00:00:00Z")));

        mockMvc.perform(multipart("/api/upload/image")
                        .file(bodyPart(new UploadRequest(null, "jpg", null, null, List.of("profile"), "optimize", true)))
                        .file(filePart()))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.uploadId").value(UPLOAD_UUID.toString()))
                .andExpect(jsonPath("$.createdAt").value("2026-01-01T00:00:00Z"))
                .andExpect(jsonPath("$.async").value(true));

        verify(startImageUpload).start(
                org.mockito.ArgumentMatchers.argThat(request -> Boolean.TRUE.equals(request.async())),
                any(),
                eq(3L),
                eq("image/jpeg"));
    }

    @Test
    void missingUploadIsNotFound() throws Exception {
        when(startImageUpload.start(any(), any(), anyLong(), any()))
                .thenThrow(new UploadNotFoundException("missing"));

        mockMvc.perform(multipart("/api/upload/image")
                        .file(bodyPart(new UploadRequest(null, "jpg", null, null, null, null, null)))
                        .file(filePart()))
                .andExpect(status().isNotFound());
    }

    @Test
    void badInputIsBadRequest() throws Exception {
        when(startImageUpload.start(any(), any(), anyLong(), any()))
                .thenThrow(new IllegalArgumentException("the uploaded file is empty"));

        mockMvc.perform(multipart("/api/upload/image")
                        .file(bodyPart(new UploadRequest(null, "jpg", null, null, null, null, null)))
                        .file(filePart()))
                .andExpect(status().isBadRequest());
    }

    @Test
    void missingFilePartIsBadRequest() throws Exception {
        mockMvc.perform(multipart("/api/upload/image")
                        .file(bodyPart(new UploadRequest(null, "jpg", null, null, null, null, null))))
                .andExpect(status().isBadRequest());
    }

    @Test
    void aDeniedPermissionIsForbidden() throws Exception {
        when(startImageUpload.start(any(), any(), anyLong(), any()))
                .thenThrow(new UploadPermissionDeniedException("the upload permission is unknown"));

        mockMvc.perform(multipart("/api/upload/image")
                        .file(bodyPart(new UploadRequest(null, "jpg", null, null, null, null, null)))
                        .file(filePart()))
                .andExpect(status().isForbidden());
    }

    @Test
    void anExpiredOrExhaustedPermissionIsForbidden() throws Exception {
        when(startImageUpload.start(any(), any(), anyLong(), any()))
                .thenThrow(new UploadPermissionExpiredException("the upload permission expired"))
                .thenThrow(new UploadPermissionExhaustedException("the upload permission has no remaining uses"));

        for (var attempt = 0; attempt < 2; attempt++) {
            mockMvc.perform(multipart("/api/upload/image")
                            .file(bodyPart(new UploadRequest(null, "jpg", null, null, null, null, null)))
                            .file(filePart()))
                    .andExpect(status().isForbidden());
        }
    }

    @Test
    void anUploadAboveTheIntakeLimitIsPayloadTooLarge() throws Exception {
        when(startImageUpload.start(any(), any(), anyLong(), any()))
                .thenThrow(new UploadTooLargeException("the uploaded file is larger than the intake limit"));

        mockMvc.perform(multipart("/api/upload/image")
                        .file(bodyPart(new UploadRequest(null, "jpg", null, null, null, null, null)))
                        .file(filePart()))
                .andExpect(status().isPayloadTooLarge());
    }

    @Test
    void unexpectedFailureIsServerError() throws Exception {
        when(startImageUpload.start(any(), any(), anyLong(), any()))
                .thenThrow(new RuntimeException("boom"));

        mockMvc.perform(multipart("/api/upload/image")
                        .file(bodyPart(new UploadRequest(null, "jpg", null, null, null, null, null)))
                        .file(filePart()))
                .andExpect(status().isInternalServerError());
    }

    private MockMultipartFile bodyPart(UploadRequest body) throws Exception {
        return new MockMultipartFile("body", "", MediaType.APPLICATION_JSON_VALUE,
                objectMapper.writeValueAsBytes(body));
    }

    private static MockMultipartFile filePart() {
        return new MockMultipartFile("file", "image.jpg", MediaType.IMAGE_JPEG_VALUE, new byte[3]);
    }
}