package com.example.media.api.web;

import com.example.media.api.upload.DeleteUpload;
import com.example.media.contract.upload.UploadKey;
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
public class AdminUploadController {
    private final DeleteUpload deleteUpload;

    @DeleteMapping(path = "/upload/{uploadKey}")
    ResponseEntity<Void> delete(@PathVariable String uploadKey) {
        deleteUpload.delete(new UploadKey(uploadKey));
        return ResponseEntity.noContent().build();
    }
}
