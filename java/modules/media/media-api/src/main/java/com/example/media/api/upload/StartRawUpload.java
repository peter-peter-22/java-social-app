package com.example.media.api.upload;

import com.example.media.contract.asset.AssetDeliveryProtocol;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

import java.io.InputStream;
import java.util.List;

/** Stores opaque bytes and immediately finalizes the original, without workers or metadata. */
@Service
@RequiredArgsConstructor
public class StartRawUpload {
    private final UploadPreparation uploadPreparation;
    private final CompleteMediaUpload completeMediaUpload;

    public StartMediaUpload.StartResult start(
            StartMediaUpload.Request request, InputStream content, long bytes, @Nullable String contentType) {
        var file = uploadPreparation.validate(request, bytes, contentType);
        if ((request.eagerTransformationNames() != null && !request.eagerTransformationNames().isEmpty())
                || request.incomingTransformationName() != null)
            throw new IllegalArgumentException("raw uploads do not support transformations");
        if (Boolean.TRUE.equals(request.async()))
            throw new IllegalArgumentException("raw uploads do not support async processing");
        var prepared = uploadPreparation.prepare(request, file, content, AssetDeliveryProtocol.RAW, List.of(), null);
        return StartMediaUpload.StartResult.blocking(
                prepared.key(), completeMediaUpload.completeOriginal(prepared.attemptId()));
    }
}