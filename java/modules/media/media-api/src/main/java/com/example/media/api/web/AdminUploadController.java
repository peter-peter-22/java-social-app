package com.example.media.api.web;

import com.example.media.api.upload.DeleteUpload;
import com.example.media.contract.upload.UploadKey;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The admin's upload endpoint, guarded by the {@link AdminKeyFilter}. It only maps HTTP: the path
 * becomes the use case's request.
 *
 * <p>{@code DELETE /api/admin/upload/{uploadKey}} deletes the finalized upload of the key with its
 * variants and marks their assets deleted. The objects are removed by a separate cleanup, so a
 * successful answer means the upload is no longer readable. The answer is 204; an unknown upload is
 * 404, and an unexpected failure is 500.</p>
 */
@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
@NullMarked
@Tag(name = "admin-upload", description = "Upload deletion (admin backend only).")
public class AdminUploadController {
    private final DeleteUpload deleteUpload;

    @Operation(
            summary = "Delete a finalized upload",
            description = "Deletes the variant rows and the upload row; assets move to DELETED and "
                    + "their objects are removed by the cleanup. A successful answer means the upload "
                    + "is no longer readable; the key can be re-uploaded.",
            security = @SecurityRequirement(name = "adminKey"),
            responses = {
                    @ApiResponse(responseCode = "204", description = "Deleted; objects follow via cleanup.")
            })
    @DeleteMapping(path = "/upload/{uploadKey}")
    ResponseEntity<Void> delete(@PathVariable String uploadKey) {
        deleteUpload.delete(new UploadKey(uploadKey));
        return ResponseEntity.noContent().build();
    }
}
