package com.example.media.api.read;

import com.example.media.api.upload.UploadNotFoundException;
import com.example.media.contract.manifest.UploadManifest;
import com.example.media.contract.port.UploadRegistry;
import com.example.media.contract.upload.UploadId;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.springframework.stereotype.Service;

/** Reads the finalized, displayable manifest of one upload for an administrative consumer. */
@Service
@RequiredArgsConstructor
@NullMarked
public class ReadUploadManifest {
    private final UploadRegistry uploadRegistry;

    public UploadManifest read(UploadId uploadId) {
        return uploadRegistry.findManifest(uploadId)
                .orElseThrow(() -> new UploadNotFoundException(
                        "no finalized, ready upload with id: " + uploadId.value()));
    }
}
