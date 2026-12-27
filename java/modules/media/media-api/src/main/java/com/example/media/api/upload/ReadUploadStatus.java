package com.example.media.api.upload;

import com.example.media.contract.asset.Asset;
import com.example.media.contract.port.AssetStore;
import com.example.media.contract.port.UploadRegistry;
import com.example.media.contract.upload.UploadId;
import com.example.media.contract.upload.UploadStatus;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/**
 * Reads the administrative status of an upload id: a finalized upload is {@code SUCCESS} with its
 * original file version; an id without a finalized upload is {@code UploadNotFoundException}.
 */
@Service
@RequiredArgsConstructor
@NullMarked
public class ReadUploadStatus {
    private final UploadRegistry uploadRegistry;
    private final AssetStore assetStore;

    public record Result(UploadId uploadId, UploadStatus status, @Nullable String version) {
    }

    public Result read(UploadId uploadId) {
        var upload = uploadRegistry.findUpload(uploadId)
                .orElseThrow(() -> new UploadNotFoundException("no finalized upload: " + uploadId.value()));
        var version = assetStore.findAsset(upload.region(), upload.assetId())
                .map(Asset::version)
                .orElse(null);
        return new Result(uploadId, UploadStatus.SUCCESS, version);
    }
}
