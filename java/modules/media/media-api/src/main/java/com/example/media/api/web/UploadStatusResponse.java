package com.example.media.api.web;

import com.example.media.contract.upload.UploadStatus;
import org.jspecify.annotations.Nullable;

/**
 * The administrative status of an upload key. {@code version} is the original file version when
 * the status is {@code SUCCESS}.
 */
public record UploadStatusResponse(
        String uploadKey,
        UploadStatus status,
        @Nullable String version
) {
}
