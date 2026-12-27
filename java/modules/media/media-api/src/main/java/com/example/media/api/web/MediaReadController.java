package com.example.media.api.web;

import com.example.media.api.read.ReadCacheProperties;
import com.example.media.api.read.ReadOriginal;
import com.example.media.api.read.ReadVariant;
import com.example.media.api.read.StoredFile;
import com.example.media.api.security.DownloadCredential;
import com.example.media.contract.upload.UploadId;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * The client's read endpoints for every media kind. They only map HTTP: the path becomes the use
 * case's request, and the stored file becomes a streamed response. The extension in the path is
 * cosmetic; it is what a browser displays the media with when the URL is opened directly. The
 * `image`, `video`, and `raw` segments are separate URL spaces so a client can tell the
 * media kinds apart, while the read use cases stay media-agnostic.
 *
 * <p>The upload's cache version (decimal epoch milliseconds) is the last path segment before the
 * cosmetic extension, so every read URL of one upload version is immutable. A variant that holds
 * more than one object — an HLS master playlist, its track playlists, and the segments — is read by
 * appending the object's path relative to the variant to the variant's URL, including the file
 * extension; the player resolves those paths relative to the master playlist's URL. The {@code e},
 * {@code s}, and {@code k} query parameters carry the download credential. A public read ignores the
 * credential and answers with the immutable public cache header; a private read requires a valid
 * credential and answers with the short private cache header. The use case enforces the visibility
 * and version rules. Every media response carries {@code Referrer-Policy: no-referrer}, so a
 * token-bearing URL never leaks through a cross-origin referrer.</p>
 */
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
@NullMarked
@Tag(name = "read", description = "Client read endpoints: originals, variant entries, and variant objects by relative path.")
public class MediaReadController {
    /** The header that keeps token-bearing read URLs out of cross-origin referrers. */
    private static final String REFERRER_POLICY = "Referrer-Policy";

    private final ReadOriginal readOriginal;
    private final ReadVariant readVariant;
    private final ReadCacheProperties cacheProperties;

    @Operation(
            summary = "Read the original file",
            description = "One URL of one upload version is immutable. The extension is cosmetic. "
                    + "A public read ignores the credential; a private read is 403 without a valid "
                    + "`e`, `s`, `k` trio for the file being read. Answers carry Referrer-Policy: no-referrer.",
            responses = {
                    @ApiResponse(responseCode = "200", description = "The stored bytes with the stored content type.",
                            content = @Content(mediaType = "application/octet-stream",
                                    schema = @Schema(type = "string", format = "binary"))),
                    @ApiResponse(responseCode = "403", description = "Private file without a valid download credential.")
            })
    @GetMapping(path = {
            "/get/image/{uploadId}/{version:[0-9]+}.{extension}",
            "/get/video/{uploadId}/{version:[0-9]+}.{extension}",
            "/get/raw/{uploadId}/{version:[0-9]+}.{extension}"
    })
    ResponseEntity<InputStreamResource> readOriginal(
            @Parameter(description = "The upload id.", in = ParameterIn.PATH) @PathVariable UUID uploadId,
            @Parameter(description = "The file asset version (epoch millis): one URL per version is immutable.",
                    in = ParameterIn.PATH) @PathVariable String version,
            @Parameter(description = "Cosmetic extension; the stored content type is answered.",
                    in = ParameterIn.PATH) @PathVariable String extension,
            @Parameter(description = "Token expiry (epoch seconds) of the download credential; "
                    + "all three of e, s, k are required for a private read.", in = ParameterIn.QUERY)
            @RequestParam(name = "e", required = false) @Nullable Long expires,
            @Parameter(description = "HMAC-SHA256 signature of the download credential.",
                    in = ParameterIn.QUERY)
            @RequestParam(name = "s", required = false) @Nullable String signature,
            @Parameter(description = "Signing key id of the download credential.", in = ParameterIn.QUERY)
            @RequestParam(name = "k", required = false) @Nullable String keyId
    ) {
        return toResponse(readOriginal.read(
                new UploadId(uploadId), version, credential(expires, signature, keyId)));
    }

    @Operation(
            summary = "Read a variant entry",
            description = "The entry object of one named transformation. One token opens every "
                    + "object of one file asset (an HLS variant needs this); the original and each "
                    + "variant need their own tokens.",
            responses = {
                    @ApiResponse(responseCode = "200", description = "The variant entry bytes.",
                            content = @Content(mediaType = "application/octet-stream",
                                    schema = @Schema(type = "string", format = "binary"))),
                    @ApiResponse(responseCode = "403", description = "Private file without a valid download credential.")
            })
    @GetMapping(path = {
            "/get/image/{uploadId}/{transformation}/{version:[0-9]+}.{extension}",
            "/get/video/{uploadId}/{transformation}/{version:[0-9]+}.{extension}"
    })
    ResponseEntity<InputStreamResource> readVariant(
            @Parameter(description = "The upload id.", in = ParameterIn.PATH) @PathVariable UUID uploadId,
            @Parameter(description = "The registered transformation name.", in = ParameterIn.PATH)
            @PathVariable String transformation,
            @Parameter(in = ParameterIn.PATH) @PathVariable String version,
            @Parameter(description = "Cosmetic extension; the stored content type is answered.",
                    in = ParameterIn.PATH) @PathVariable String extension,
            @Parameter(in = ParameterIn.QUERY) @RequestParam(name = "e", required = false) @Nullable Long expires,
            @Parameter(in = ParameterIn.QUERY) @RequestParam(name = "s", required = false) @Nullable String signature,
            @Parameter(in = ParameterIn.QUERY) @RequestParam(name = "k", required = false) @Nullable String keyId
    ) {
        return toResponse(readVariant.read(
                new UploadId(uploadId), transformation, version, credential(expires, signature, keyId)));
    }

    /**
     * Reads one object of a variant by its path relative to the variant's prefix. The relative path
     * keeps the object's extension, because it is the object's name, not a cosmetic suffix.
     */
    @Operation(
            summary = "Read one object of a variant",
            description = "Appends the object's path relative to the variant to the variant URL. "
                    + "An HLS player resolves the master playlist, track playlists, and segments "
                    + "relative to the master playlist's URL.",
            responses = {
                    @ApiResponse(responseCode = "200", description = "The variant object bytes.",
                            content = @Content(mediaType = "application/octet-stream",
                                    schema = @Schema(type = "string", format = "binary"))),
                    @ApiResponse(responseCode = "403", description = "Private file without a valid download credential.")
            })
    @GetMapping(path = {
            "/get/image/{uploadId}/{transformation}/{version:[0-9]+}/{*relativePath}",
            "/get/video/{uploadId}/{transformation}/{version:[0-9]+}/{*relativePath}"
    })
    ResponseEntity<InputStreamResource> readVariantFile(
            @Parameter(description = "The upload id.", in = ParameterIn.PATH) @PathVariable UUID uploadId,
            @Parameter(description = "The registered transformation name.", in = ParameterIn.PATH)
            @PathVariable String transformation,
            @Parameter(in = ParameterIn.PATH) @PathVariable String version,
            @Parameter(description = "The object path relative to the variant, including its extension.",
                    in = ParameterIn.PATH) @PathVariable String relativePath,
            @Parameter(in = ParameterIn.QUERY) @RequestParam(name = "e", required = false) @Nullable Long expires,
            @Parameter(in = ParameterIn.QUERY) @RequestParam(name = "s", required = false) @Nullable String signature,
            @Parameter(in = ParameterIn.QUERY) @RequestParam(name = "k", required = false) @Nullable String keyId
    ) {
        return toResponse(readVariant.readFile(
                new UploadId(uploadId), transformation, version, relativePath(relativePath),
                credential(expires, signature, keyId)));
    }

    /** The catch-all capture keeps the leading separator; the object path is relative to the prefix. */
    private static String relativePath(String captured) {
        return captured.startsWith("/") ? captured.substring(1) : captured;
    }

    /** Builds the credential from the {@code e}, {@code s}, {@code k} parameters; null unless all are present. */
    private static @Nullable DownloadCredential credential(
            @Nullable Long expires,
            @Nullable String signature,
            @Nullable String keyId
    ) {
        if (expires == null || signature == null || keyId == null)
            return null;
        return new DownloadCredential(expires, signature, keyId);
    }

    private ResponseEntity<InputStreamResource> toResponse(StoredFile file) {
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(file.contentType()))
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"%s\"".formatted(file.fileName()))
                .header(HttpHeaders.CACHE_CONTROL, cacheProperties.forVisibility(file.visibility()))
                .header(REFERRER_POLICY, "no-referrer")
                .body(new InputStreamResource(file.content()));
    }
}
