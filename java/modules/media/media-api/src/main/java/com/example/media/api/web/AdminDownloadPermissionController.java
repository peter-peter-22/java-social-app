package com.example.media.api.web;

import com.example.media.api.security.DownloadTokenService;
import com.example.media.contract.upload.UploadKey;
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

import java.time.Instant;

/**
 * The admin's download-permission endpoint, guarded by the {@link AdminKeyFilter}. It only maps HTTP:
 * the body becomes the issuance request and the issued token becomes the response.
 *
 * <p>The endpoint loads one file of the finalized upload (the original, or the named variant when
 * {@code transformation} is set), computes its file version, and returns the signed token together
 * with the version path segment and the query parameters a client needs to read that file. An
 * original token does not open a variant and a variant token does not open the original: each file
 * version needs its own token. The response carries the credential itself, so it is
 * {@code Cache-Control: no-store}. An unknown upload or variant is 404, bad input is 400, an
 * unexpected failure is 500.</p>
 */
@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
@NullMarked
@Tag(name = "admin-download-permission", description = "Download token issuance (admin backend only).")
public class AdminDownloadPermissionController {
    private final DownloadTokenService downloadTokenService;

    @Operation(
            summary = "Issue a download token",
            description = "Signs one file version of one upload row (the original, or the variant "
                    + "when transformation is set). Returns the e, s, k query parameters and the "
                    + "version path segment of a read URL. One token opens every object of one file "
                    + "asset; the original and each variant need their own tokens. There is no "
                    + "revocation; keep the TTL short and never log the token.",
            security = @SecurityRequirement(name = "adminKey"),
            responses = {
                    @ApiResponse(responseCode = "200",
                            description = "The signed token with its version, expiry, and key id; Cache-Control: no-store.")
            })
    @PostMapping(path = "/download-permission", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AdminDownloadPermissionResponse> issue(@RequestBody AdminDownloadPermissionRequest body) {
        if (body.uploadKey() == null)
            throw new IllegalArgumentException("the upload key is required");
        var key = new UploadKey(body.uploadKey());
        var issued = body.transformation() == null || body.transformation().isBlank()
                ? downloadTokenService.issue(key, body.expiresInSeconds())
                : downloadTokenService.issueVariant(key, body.transformation(), body.expiresInSeconds());
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(new AdminDownloadPermissionResponse(
                        key.value(),
                        issued.uploadId().value(),
                        issued.version(),
                        Instant.ofEpochSecond(issued.expires()),
                        issued.expires(),
                        issued.signature(),
                        issued.keyId()));
    }
}