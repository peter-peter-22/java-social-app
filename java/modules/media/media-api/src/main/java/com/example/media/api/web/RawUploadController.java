package com.example.media.api.web;

import com.example.media.api.upload.StartMediaUpload;
import com.example.media.api.upload.StartRawUpload;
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
import java.util.Objects;

/** The raw upload endpoint stores and finalizes the file before responding; it never queues work. */
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
@NullMarked
@Tag(name = "upload", description = "Client upload endpoints: one multipart call per media kind.")
public class RawUploadController {
    private final StartRawUpload startRawUpload;
    private final AssetStore assetStore;

    @Operation(
            summary = "Upload an opaque raw file",
            description = "Stores and finalizes the bytes before responding; never queued. "
                    + "The extension is required but not interpreted; the stored content type "
                    + "is the multipart content type. Transformations and async=true are rejected.",
            requestBody = @RequestBody(
                    description = "Two parts: `body` (upload parameters as JSON, no transformations) and `file` (the opaque bytes).",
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
                    @ApiResponse(responseCode = "403", description = "Denied or missing upload permission.")
            })
    @PostMapping(path = "/upload/raw", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    ResponseEntity<UploadResponse> uploadRaw(
            @Parameter(description = "Upload parameters as JSON, without transformations or async.",
                    in = ParameterIn.DEFAULT)
            @RequestPart("body") UploadRequest body,
            @Parameter(description = "The opaque bytes.",
                    content = @Content(mediaType = MediaType.APPLICATION_OCTET_STREAM_VALUE,
                            schema = @Schema(type = "string", format = "binary")))
            @RequestPart("file") MultipartFile file
    ) throws IOException {
        var result = startRawUpload.start(
                new StartMediaUpload.Request(
                        body.permission(), body.extension(), body.desiredContentType(),
                        body.desiredBytes() == null ? null : body.desiredBytes().longValue(),
                        body.eagerTransformations(), body.incomingTransformation(), body.async()),
                file.getInputStream(), file.getSize(), file.getContentType());
        var upload = Objects.requireNonNull(result.upload(), "a raw upload must be finalized");
        var version = assetStore.findAsset(upload.region(), upload.assetId())
                .map(com.example.media.contract.asset.Asset::version)
                .orElseThrow(() -> new IllegalStateException(
                        "the asset of upload " + result.uploadId().value() + " is missing"));
        return ResponseEntity.ok(new UploadResponse(result.uploadId(), upload.createdAt(), false, version));
    }
}