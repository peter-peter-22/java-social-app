package com.example.media.api.web;

import com.example.media.api.MediaJsonConfiguration;
import com.example.media.api.upload.ReadUploadStatus;
import com.example.media.api.upload.UploadNotFoundException;
import com.example.media.contract.upload.UploadStatus;
import org.springframework.test.context.TestPropertySource;
import com.example.media.contract.upload.UploadId;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The status endpoint only maps HTTP: the path becomes the use case's request and the attempt
 * status becomes the response body. A key without an attempt is 404, an unexpected failure is 500.
 */
@WebMvcTest(UploadStatusController.class)
@Import(MediaJsonConfiguration.class)
@TestPropertySource(properties = "media.admin-key=test-key")
class UploadStatusControllerTest {

    @Autowired
    MockMvc mockMvc;

    private static final UUID UPLOAD_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");

    @MockitoBean
    ReadUploadStatus readUploadStatus;

    @Test
    void reportsTheAttemptStatus() throws Exception {
        when(readUploadStatus.read(any()))
                .thenReturn(new ReadUploadStatus.Result(new UploadId(UPLOAD_ID), UploadStatus.PENDING, null));

        mockMvc.perform(get("/api/admin/upload/status/11111111-1111-1111-1111-111111111111").header(AdminKeyFilter.HEADER, "test-key"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.uploadId").value("11111111-1111-1111-1111-111111111111"))
                .andExpect(jsonPath("$.status").value("PENDING"));
    }

    @Test
    void reportsTheTerminalStatus() throws Exception {
        when(readUploadStatus.read(any()))
                .thenReturn(new ReadUploadStatus.Result(new UploadId(UPLOAD_ID), UploadStatus.SUCCESS, "123"));

        mockMvc.perform(get("/api/admin/upload/status/11111111-1111-1111-1111-111111111111").header(AdminKeyFilter.HEADER, "test-key"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUCCESS"))
                .andExpect(jsonPath("$.version").value("123"));
    }

    @Test
    void missingUploadIsNotFound() throws Exception {
        when(readUploadStatus.read(any())).thenThrow(new UploadNotFoundException("missing"));

        mockMvc.perform(get("/api/admin/upload/status/22222222-2222-2222-2222-222222222222").header(AdminKeyFilter.HEADER, "test-key"))
                .andExpect(status().isNotFound());
    }

    @Test
    void unexpectedFailureIsServerError() throws Exception {
        when(readUploadStatus.read(any())).thenThrow(new RuntimeException("boom"));

        mockMvc.perform(get("/api/admin/upload/status/11111111-1111-1111-1111-111111111111").header(AdminKeyFilter.HEADER, "test-key"))
                .andExpect(status().isInternalServerError());
    }
}
