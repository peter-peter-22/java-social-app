package com.example.media.api.web;

import com.example.media.api.read.ReadUploadManifest;
import com.example.media.contract.manifest.UploadManifest;
import com.example.media.contract.upload.UploadId;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * The admin upload-manifest endpoint. It exposes only the finalized facts another service needs to
 * render an upload: versions, protocols, transformation names/version ids, and metadata. Object
 * paths, storage placement, and credential material never leave the media service.
 */
@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
@NullMarked
@Tag(name = "admin-upload-manifest", description = "Finalized upload display manifests (admin backend only).")
public class AdminUploadManifestController {
    private final ReadUploadManifest readUploadManifest;

    @Operation(
            summary = "Read a finalized upload manifest",
            description = "Returns the original and every variant of a ready upload. A missing, "
                    + "pending, or incomplete upload is 404; a partial manifest is never returned.",
            security = @SecurityRequirement(name = "adminKey"),
            responses = {
                    @ApiResponse(responseCode = "200", description = "The finalized upload manifest."),
                    @ApiResponse(responseCode = "404", description = "No finalized ready upload with this id.")
            })
    @GetMapping(path = "/upload/{uploadId}/manifest", produces = MediaType.APPLICATION_JSON_VALUE)
    UploadManifest manifest(@PathVariable UUID uploadId) {
        return readUploadManifest.read(new UploadId(uploadId));
    }
}
