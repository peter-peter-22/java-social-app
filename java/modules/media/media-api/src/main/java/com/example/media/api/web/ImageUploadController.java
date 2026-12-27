package com.example.media.api.web;

import com.example.media.api.upload.StartImageUpload;
import com.example.media.api.upload.StartMediaUpload;
import com.example.media.contract.port.AssetStore;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Encoding;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.parameters.RequestBody;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;

/**
 * The client's image upload endpoint. It only maps HTTP: the multipart parts become the use case's
 * request and file, and the accepted upload becomes the response body. A blocking upload is 200 with
 * the finalized upload; a queued upload is 202 with the {@code async} flag set, so the client knows
 * it cannot read the upload yet.
 */
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
@NullMarked
@Tag(name = "upload", description = "Client upload endpoints: one multipart call per media kind.")
public class ImageUploadController {
    private final StartImageUpload startImageUpload;
    private final AssetStore assetStore;

    @Operation(
            summary = "Upload an image",
            description = "Multipart upload with a JSON body part and a file part. "
                    + "An incoming transformation is required: the worker's result replaces the "
                    + "uploaded original with sanitized, upright media. "
                    + "A blocking upload finalizes before responding (200); a queued upload "
                    + "returns 202 with async=true and the client polls the status endpoint. "
                    + "A permission-less request is public and is accepted only while the "
                    + "deployment does not require a permission.",
            requestBody = @RequestBody(
                    description = "Two parts: `body` (upload parameters as JSON) and `file` (the image bytes).",
                    required = true,
                    content = @Content(
                            mediaType = MediaType.MULTIPART_FORM_DATA_VALUE,
                            schema = @Schema(type = "object"),
                            encoding = {
                                    @Encoding(name = "body",
                                            contentType = MediaType.APPLICATION_JSON_VALUE),
                                    @Encoding(name = "file",
                                            contentType = MediaType.APPLICATION_OCTET_STREAM_VALUE)
                            })),
            responses = {
                    @ApiResponse(responseCode = "200", description = "Finalized upload; version is its read cache version."),
                    @ApiResponse(responseCode = "202", description = "Queued upload; version is null until it finalizes."),
                    @ApiResponse(responseCode = "403", description = "Denied or missing upload permission.")
            })
    @PostMapping(path = "/upload/image", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    ResponseEntity<UploadResponse> uploadImage(
            @Parameter(description = "Upload parameters as JSON; constraints of a presented permission are authoritative.",
                    in = ParameterIn.DEFAULT)
            @RequestPart("body") UploadRequest body,
            @Parameter(description = "The image bytes.",
                    content = @Content(mediaType = MediaType.APPLICATION_OCTET_STREAM_VALUE,
                            schema = @Schema(type = "string", format = "binary")))
            @RequestPart("file") MultipartFile file
    ) throws IOException {
        var result = startImageUpload.start(
                new StartMediaUpload.Request(
                        body.permission(),
                        body.extension(),
                        body.desiredContentType(),
                        body.desiredBytes() == null ? null : body.desiredBytes().longValue(),
                        body.eagerTransformations(),
                        body.incomingTransformation(),
                        body.async()),
                file.getInputStream(),
                file.getSize(),
                file.getContentType());
        if (result.upload() != null) {
            var version = assetStore.findAsset(result.upload().region(), result.upload().assetId())
                    .map(com.example.media.contract.asset.Asset::version)
                    .orElseThrow(() -> new IllegalStateException(
                            "the asset of upload " + result.uploadId().value() + " is missing"));
            return ResponseEntity.ok(
                    new UploadResponse(result.uploadId(), result.upload().createdAt(), false, version));
        }
        return ResponseEntity.accepted()
                .body(new UploadResponse(result.uploadId(), result.acceptedAt(), true, null));
    }
}