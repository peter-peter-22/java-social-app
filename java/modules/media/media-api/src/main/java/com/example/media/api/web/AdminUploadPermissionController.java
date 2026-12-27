package com.example.media.api.web;

import com.example.media.api.security.UploadPermissionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The admin's upload-permission endpoint, guarded by the {@link AdminKeyFilter}. It only maps HTTP:
 * the body becomes the use case's request and the issued permission becomes the response.
 *
 * <p>The issuer holds the Ed25519 private key; the controller mints the permission's fresh upload
 * id and returns the id together with the signed token. The response carries the raw token, so it
 * is {@code Cache-Control: no-store}; a credential must not be cached. Bad input is 400, an
 * unexpected failure is 500.</p>
 */
@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
@NullMarked
@Tag(name = "admin-upload-permission", description = "Upload permission issuance (admin backend only).")
public class AdminUploadPermissionController {
    private final UploadPermissionService uploadPermissionService;

    @Operation(
            summary = "Issue an upload permission",
            description = "Mints one stateless Ed25519-signed up3_ bearer token carrying the upload "
                    + "id, constraints, expiry, visibility, and use budget; no database row is stored, "
                    + "so the caller must keep the returned token and upload id. The answer is "
                    + "Cache-Control: no-store; never log the token.",
            security = @SecurityRequirement(name = "adminKey"),
            responses = {
                    @ApiResponse(responseCode = "200", description = "The issued permission with its upload id and raw token.")
            })
    @PostMapping(path = "/upload-permission", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AdminUploadPermissionResponse> issue(@RequestBody AdminUploadPermissionRequest body) {
        var issued = uploadPermissionService.issue(new UploadPermissionService.Request(
                body.extension(),
                body.contentType(),
                body.maxBytes(),
                body.eagerTransformations(),
                body.incomingTransformation(),
                body.visibility(),
                body.expiresInSeconds(),
                body.maxUses(),
                body.webhookEnabled()));
        var permission = issued.permission();
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(new AdminUploadPermissionResponse(
                        permission.uploadId(),
                        issued.token(),
                        permission.expiresAt(),
                        permission.maxUses()));
    }
}
