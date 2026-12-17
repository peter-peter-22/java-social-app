package com.example.media.api.upload;

import com.example.media.contract.asset.Asset;
import com.example.media.contract.port.AssetStore;
import com.example.media.contract.port.UploadRegistry;
import com.example.media.contract.upload.UploadKey;
import com.example.media.contract.upload.UploadStatus;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/**
 * Reads the administrative status of an upload key: a finalized upload is {@code SUCCESS} with its
 * original file version; a key without a finalized upload is {@code UploadNotFoundException}.
 */
@Service
@RequiredArgsConstructor
@NullMarked
public class ReadUploadStatus {
    private final UploadRegistry uploadRegistry;
    private final AssetStore assetStore;

    public record Result(UploadKey key, UploadStatus status, @Nullable String version) {
    }

    public Result read(UploadKey key) {
        var upload = uploadRegistry.findUpload(key)
                .orElseThrow(() -> new UploadNotFoundException("no finalized upload: " + key.value()));
        var version = assetStore.findAsset(upload.assetId())
                .map(Asset::version)
                .orElse(null);
        return new Result(key, UploadStatus.SUCCESS, version);
    }
}
