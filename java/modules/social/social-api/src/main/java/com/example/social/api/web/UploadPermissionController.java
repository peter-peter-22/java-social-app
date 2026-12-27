package com.example.social.api.web;

import com.example.social.api.media.MediaReceiptNotFoundException;
import com.example.social.api.media.RequestUploadPermission;
import com.example.social.api.media.UploadPolicy;
import com.example.social.api.openapi.OpenApiConfig;
import com.example.social.api.security.SecurityConfiguration;
import com.example.social.contract.media.UploadPurpose;
import com.example.social.contract.user.UserId;
import com.example.social.contract.port.UploadReceiptRegistry;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Issues a social upload receipt and the media permission token the browser presents to the media
 * upload endpoint. The raw token is a credential: the response is no-store and nothing logs it.
 */
@RestController
@RequestMapping("/api/upload-permissions")
@RequiredArgsConstructor
@NullMarked
@Tag(name = "upload-permissions", description = "Issue upload permissions for posts and profile media.")
public class UploadPermissionController {
    private final RequestUploadPermission requestUploadPermission;
    private final UploadReceiptRegistry receipts;

    @Operation(summary = "Request an upload permission",
            description = "Validates the social upload purpose and file facts, stores a receipt, and "
                    + "returns the one-time media permission token plus the exact upload constraints.",
            security = @SecurityRequirement(name = OpenApiConfig.BEARER_JWT_SCHEME),
            responses = {
                    @ApiResponse(responseCode = "200", description = "The receipt and one-time permission token."),
                    @ApiResponse(responseCode = "400", description = "The file type is not allowed for the purpose."),
                    @ApiResponse(responseCode = "429", description = "The per-user upload-permission quota is exhausted.")
            })
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<IssuedUploadPermissionResponse> issue(
            JwtAuthenticationToken authentication,
            @Valid @RequestBody UploadPermissionRequest body
    ) {
        var caller = SecurityConfiguration.authenticatedUser(authentication.getToken());
        var issued = requestUploadPermission.issue(
                new UserId(caller.userId()),
                new RequestUploadPermission.Request(body.purpose(), body.extension(), body.contentType()));
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(new IssuedUploadPermissionResponse(
                        issued.receiptId(),
                        issued.uploadId().value(),
                        issued.permission(),
                        issued.expiresAt(),
                        UploadRequirementsResponse.of(issued.policy(), issued.extension(), issued.contentType())));
    }

    @Operation(summary = "Read an upload receipt status",
            description = "Returns the receipt status for the authenticated owner. READY means the media "
                    + "upload is ready for confirmation; FAILED means the async transformation failed.",
            security = @SecurityRequirement(name = OpenApiConfig.BEARER_JWT_SCHEME),
            responses = {
                    @ApiResponse(responseCode = "200", description = "The receipt status."),
                    @ApiResponse(responseCode = "404", description = "Unknown receipt or not owned by the caller.")
            })
    @GetMapping(path = "/{receiptId}", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<UploadReceiptStatusResponse> status(
            JwtAuthenticationToken authentication,
            @PathVariable UUID receiptId
    ) {
        var caller = SecurityConfiguration.authenticatedUser(authentication.getToken());
        var receipt = receipts.findById(receiptId)
                .filter(found -> found.ownerId().value().equals(caller.userId()))
                .orElseThrow(() -> new MediaReceiptNotFoundException("unknown upload receipt: " + receiptId));
        return ResponseEntity.ok()
                .body(new UploadReceiptStatusResponse(
                        receipt.id(), receipt.uploadId(), receipt.status(), receipt.expiresAt()));
    }

    public record UploadPermissionRequest(
            @NotNull UploadPurpose purpose,
            @NotBlank String extension,
            @NotBlank String contentType
    ) {
    }

    public record IssuedUploadPermissionResponse(
            UUID receiptId,
            UUID uploadId,
            String permission,
            Instant expiresAt,
            UploadRequirementsResponse upload
    ) {
    }

    public record UploadRequirementsResponse(
            String kind,
            String extension,
            String contentType,
            long maxBytes,
            String incomingTransformation,
            List<String> eagerTransformations,
            boolean async
    ) {
        static UploadRequirementsResponse of(UploadPolicy policy, String extension, String contentType) {
            return new UploadRequirementsResponse(
                    policy.mediaKind().name(),
                    extension,
                    contentType,
                    policy.maxBytes(),
                    policy.incomingTransformation(),
                    policy.eagerTransformations(),
                    policy.async());
        }
    }
}
