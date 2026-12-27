package com.example.media.api.web;

import com.example.media.api.MediaJsonConfiguration;
import com.example.media.api.upload.StartMediaUpload;
import com.example.media.api.upload.StartRawUpload;
import com.example.media.contract.asset.*;
import com.example.media.contract.port.AssetStore;
import com.example.media.contract.upload.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(RawUploadController.class)
@Import(MediaJsonConfiguration.class)
class RawUploadControllerTest {
    private static final UUID UPLOAD_UUID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UploadId UPLOAD_ID = new UploadId(UPLOAD_UUID);

    @Autowired
    MockMvc mockMvc;
    @MockitoBean
    StartRawUpload startRawUpload;
    @MockitoBean
    AssetStore assetStore;

    @Test
    void mapsMultipartConstraintsAndContentTypeAndReturnsTheFinalizedVersion() throws Exception {
        var asset = new Asset(AssetId.generate(), new AssetPlacement("eu-west", "uploads"), AssetStatus.READY,
                AssetDeliveryProtocol.RAW, "application/pdf", "original.pdf", "pdf", false, 3,
                List.of("original.pdf"), null, null, Instant.parse("2026-01-01T00:00:00Z"));
        var upload = new Upload(UPLOAD_ID, "eu-west", asset.id(), UploadVisibility.PUBLIC, asset.createdAt());
        when(assetStore.findAsset("eu-west", asset.id())).thenReturn(Optional.of(asset));
        when(startRawUpload.start(any(), any(), anyLong(), any()))
                .thenReturn(new StartMediaUpload.StartResult(UPLOAD_ID, upload, null));

        mockMvc.perform(multipart("/api/upload/raw")
                        .file(bodyPart())
                        .file(new MockMultipartFile("file", "document.pdf", "application/pdf", new byte[]{1, 2, 3})))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.uploadId").value(UPLOAD_UUID.toString()))
                .andExpect(jsonPath("$.async").value(false))
                .andExpect(jsonPath("$.version").value("1767225600000"));
        verify(startRawUpload).start(eq(new StartMediaUpload.Request(
                "up1_token", "pdf", "application/pdf", 3L, null, null, null)),
                any(), eq(3L), eq("application/pdf"));
    }

    @Test
    void invalidRawOptionsAreBadRequest() throws Exception {
        when(startRawUpload.start(any(), any(), anyLong(), any())).thenThrow(new IllegalArgumentException("invalid"));
        mockMvc.perform(multipart("/api/upload/raw").file(bodyPart())
                        .file(new MockMultipartFile("file", "document.pdf", "application/pdf", new byte[3])))
                .andExpect(status().isBadRequest());
    }

    @Test
    void deniedPermissionIsForbidden() throws Exception {
        when(startRawUpload.start(any(), any(), anyLong(), any()))
                .thenThrow(new UploadPermissionDeniedException("denied"));
        mockMvc.perform(multipart("/api/upload/raw").file(bodyPart())
                        .file(new MockMultipartFile("file", "document.pdf", "application/pdf", new byte[3])))
                .andExpect(status().isForbidden());
    }

    private static MockMultipartFile bodyPart() {
        return new MockMultipartFile("body", "", "application/json", """
                {"permission":"up1_token","extension":"pdf",
                 "desiredContentType":"application/pdf","desiredBytes":3}
                """.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
}