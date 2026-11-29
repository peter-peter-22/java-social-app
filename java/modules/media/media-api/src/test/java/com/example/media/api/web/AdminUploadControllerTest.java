package com.example.media.api.web;

import com.example.media.api.upload.DeleteUpload;
import com.example.media.api.upload.UploadNotFoundException;
import com.example.media.contract.upload.UploadKey;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The admin delete-upload endpoint only maps HTTP: the path becomes the use case's request and a
 * successful deletion is 204. The {@link AdminKeyFilter} guards it: a missing or wrong key is 401.
 * An unknown upload is 404, an unexpected failure is 500.
 */
@WebMvcTest(AdminUploadController.class)
@TestPropertySource(properties = "media.admin-key=test-key")
class AdminUploadControllerTest {

    @Autowired
    MockMvc mockMvc;

    @MockitoBean
    DeleteUpload deleteUpload;

    @Test
    void deletesAnUpload() throws Exception {
        mockMvc.perform(delete("/api/admin/upload/cover_123")
                        .header(AdminKeyFilter.HEADER, "test-key"))
                .andExpect(status().isNoContent());

        verify(deleteUpload).delete(new UploadKey("cover_123"));
    }

    @Test
    void aMissingKeyIsUnauthorized() throws Exception {
        mockMvc.perform(delete("/api/admin/upload/cover_123"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void aWrongKeyIsUnauthorized() throws Exception {
        mockMvc.perform(delete("/api/admin/upload/cover_123")
                        .header(AdminKeyFilter.HEADER, "wrong"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void anUnknownUploadIsNotFound() throws Exception {
        doThrow(new UploadNotFoundException("missing")).when(deleteUpload).delete(any());

        mockMvc.perform(delete("/api/admin/upload/missing")
                        .header(AdminKeyFilter.HEADER, "test-key"))
                .andExpect(status().isNotFound());
    }

    @Test
    void unexpectedFailureIsServerError() throws Exception {
        doThrow(new RuntimeException("boom")).when(deleteUpload).delete(any());

        mockMvc.perform(delete("/api/admin/upload/cover_123")
                        .header(AdminKeyFilter.HEADER, "test-key"))
                .andExpect(status().isInternalServerError());
    }
}
