package com.example.media.api.upload;

import com.example.media.contract.asset.AssetDeliveryProtocol;
import io.micrometer.core.instrument.MeterRegistry;
import org.jspecify.annotations.NullMarked;
import org.springframework.stereotype.Component;

/**
 * The upload lifecycle counters of the media API.
 *
 * <p>The tags are bounded: the media kind and the two-value async flag on start, the media kind on
 * finalize, and the media kind plus a small failure vocabulary on failure. Upload ids, asset ids,
 * and transformation names stay in traces and logs, never in metric tags.</p>
 */
@Component
@NullMarked
public class MediaUploadMetrics {

    private final MeterRegistry registry;

    public MediaUploadMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    /** Maps the wire delivery protocol to the bounded metric kind (image, video, or raw). */
    public static String kindOf(AssetDeliveryProtocol protocol) {
        return switch (protocol) {
            case IMAGE -> "image";
            case VIDEO, HLS_CMAF -> "video";
            case RAW -> "raw";
        };
    }

    public void started(String kind, boolean async) {
        registry.counter("media.upload.started",
                "media.kind", kind, "async", Boolean.toString(async)).increment();
    }

    public void finalized(String kind) {
        registry.counter("media.upload.finalized", "media.kind", kind).increment();
    }

    public void failed(String kind, String reason) {
        registry.counter("media.upload.failed",
                "media.kind", kind, "reason", reason).increment();
    }
}
