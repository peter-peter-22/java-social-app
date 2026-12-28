package com.example.media.api.upload;

import com.example.media.contract.asset.AssetDeliveryProtocol;
import com.example.media.contract.worker.UploadJobContext;
import com.example.observability.MdcContext;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

import java.io.InputStream;
import java.util.List;
import java.util.Map;

/** Stores opaque bytes and immediately finalizes the original, without workers or metadata. */
@Slf4j
@Service
@RequiredArgsConstructor
public class StartRawUpload {
    private final UploadPreparation uploadPreparation;
    private final CompleteMediaUpload completeMediaUpload;
    private final FailMediaUpload failMediaUpload;
    private final MediaUploadMetrics metrics;
    private final ObservationRegistry observations;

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
        var region = prepared.stagingPlacement().homeRegion();
        var observation = Observation.createNotStarted("media.upload.start", observations)
                .lowCardinalityKeyValue("media.kind", "raw")
                .lowCardinalityKeyValue("async", "false")
                .highCardinalityKeyValue("upload.id", job.uploadId().value().toString())
                .highCardinalityKeyValue("region", region);
        return observation.observe(() -> {
            try (var ignored = MdcContext.with(Map.of(
                    "upload.id", job.uploadId().value().toString(),
                    "media.kind", "raw",
                    "region", region))) {
                metrics.started("raw", false);
                log.info("Upload accepted uploadId={} kind=raw async=false bytes={} region={}",
                        job.uploadId().value(), bytes, region);
                try {
                    return StartMediaUpload.StartResult.blocking(
                            prepared.uploadId(), completeMediaUpload.completeOriginal(job));
                } catch (RuntimeException e) {
                    failMediaUpload.fail(job);
                    throw e;
                }
            }
        });
    }
}
