package com.example.media.api.web;

import com.example.media.api.upload.StartImageUpload;
import com.example.media.api.upload.StartMediaUpload;
import com.example.media.contract.port.AssetStore;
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
public class ImageUploadController {
    private final StartImageUpload startImageUpload;
    private final AssetStore assetStore;

    @PostMapping(path = "/upload/image", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    ResponseEntity<UploadResponse> uploadImage(
            @RequestPart("body") UploadRequest body,
            @RequestPart("file") MultipartFile file
    ) throws IOException {
        var result = startImageUpload.start(
                new StartMediaUpload.Request(
                        body.permission(),
                        body.uploadKey(),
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
            var version = assetStore.findAsset(result.upload().assetId())
                    .map(com.example.media.contract.asset.Asset::version)
                    .orElseThrow(() -> new IllegalStateException(
                            "the asset of upload " + result.key().value() + " is missing"));
            return ResponseEntity.ok(
                    new UploadResponse(result.key().value(), result.upload().createdAt(), false, version));
        }
        return ResponseEntity.accepted()
                .body(new UploadResponse(result.key().value(), result.acceptedAt(), true, null));
    }
}