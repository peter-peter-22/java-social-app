package com.example.media.api.upload;

import com.example.media.contract.asset.AssetDeliveryProtocol;
import com.example.media.contract.worker.UploadJobContext;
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
    private final FailMediaUpload failMediaUpload;

    public StartMediaUpload.StartResult start(
            StartMediaUpload.Request request, InputStream content, long bytes, @Nullable String contentType) {
        var file = uploadPreparation.validate(request, bytes, contentType);
        if ((request.eagerTransformationNames() != null && !request.eagerTransformationNames().isEmpty())
                || request.incomingTransformationName() != null)
            throw new IllegalArgumentException("raw uploads do not support transformations");
        if (Boolean.TRUE.equals(request.async()))
            throw new IllegalArgumentException("raw uploads do not support async processing");
        var prepared = uploadPreparation.prepare(request, file, content, AssetDeliveryProtocol.RAW, List.of(), null);
        var job = new UploadJobContext(
                prepared.uploadId(), prepared.originalAssetId(), prepared.originalFile(), List.of(), null,
                prepared.visibility(), prepared.webhookEnabled());
        try {
            return StartMediaUpload.StartResult.blocking(
                    prepared.uploadId(), completeMediaUpload.completeOriginal(job));
        } catch (RuntimeException e) {
            failMediaUpload.fail(job);
            throw e;
        }
    }
}
