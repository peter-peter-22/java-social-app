package com.example.media.api.web;

import com.example.media.api.upload.ReadUploadStatus;
import com.example.media.contract.upload.UploadId;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * The administrative upload status endpoint, guarded by the {@link AdminKeyFilter}. It reports a
 * finalized upload with its version; an upload id without a finalized upload is 404.
 */
@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
@NullMarked
@Tag(name = "admin-upload-status", description = "Administrative upload status lookup.")
public class UploadStatusController {
    private final ReadUploadStatus readUploadStatus;

    @Operation(
            summary = "Read an upload status",
            description = "Returns SUCCESS and the original file version when the upload is finalized; "
                    + "an upload id without a finalized upload is 404.",
            responses = {
                    @ApiResponse(responseCode = "200", description = "The finalized upload status; version only on SUCCESS."),
                    @ApiResponse(responseCode = "404", description = "No finalized upload for the id.")
            })
    @GetMapping(path = "/upload/status/{uploadId}")
    ResponseEntity<UploadStatusResponse> status(@PathVariable UUID uploadId) {
        var result = readUploadStatus.read(new UploadId(uploadId));
        return ResponseEntity.ok(new UploadStatusResponse(result.uploadId(), result.status(), result.version()));
    }
}
