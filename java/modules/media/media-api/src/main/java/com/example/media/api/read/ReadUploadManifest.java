package com.example.media.api.read;

import com.example.media.api.upload.UploadNotFoundException;
import com.example.media.contract.manifest.UploadManifest;
import com.example.media.contract.port.UploadRegistry;
import com.example.media.contract.upload.UploadKey;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.springframework.stereotype.Service;

/** Reads the finalized, displayable manifest of one upload for an administrative consumer. */
@Service
@RequiredArgsConstructor
@NullMarked
public class ReadUploadManifest {
    private final UploadRegistry uploadRegistry;

    public UploadManifest read(UploadKey key) {
        return uploadRegistry.findManifest(key)
                .orElseThrow(() -> new UploadNotFoundException(
                        "no finalized, ready upload with key: " + key.value()));
    }
}
