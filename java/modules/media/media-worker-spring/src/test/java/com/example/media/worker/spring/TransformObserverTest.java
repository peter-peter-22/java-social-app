package com.example.media.worker.spring;

import com.example.media.contract.asset.AssetDeliveryProtocol;
import com.example.media.contract.asset.AssetId;
import com.example.media.contract.asset.AssetPlacement;
import com.example.media.contract.object.ObjectRef;
import com.example.media.contract.transformation.ImageEncoding;
import com.example.media.contract.transformation.ImageTransformationSpec;
import com.example.media.contract.upload.UploadId;
import com.example.media.contract.upload.UploadVisibility;
import com.example.media.contract.worker.ImageTransformCommand;
import com.example.media.contract.worker.OriginalFile;
import com.example.media.contract.worker.PlannedImageOutput;
import com.example.media.contract.worker.UploadJobContext;
import com.example.media.contract.worker.WorkerBusyException;
import com.example.media.contract.worker.WorkerMedia;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.observation.ObservationRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TransformObserverTest {

    private static final UploadJobContext JOB = new UploadJobContext(
            UploadId.generate(), AssetId.generate(),
            new OriginalFile(AssetDeliveryProtocol.IMAGE, "image/jpeg", "jpg", "original.jpg", 3),
            List.of(), "incoming", UploadVisibility.PUBLIC, false);
    private static final ImageTransformCommand COMMAND = new ImageTransformCommand(
            JOB,
            new ObjectRef("eu-west", "staging", "3f2b/original_jpg"),
            List.of(new PlannedImageOutput(
                    null,
                    new AssetPlacement("eu-west", "staging"),
                    new ImageTransformationSpec(null, null, null, new ImageEncoding.Webp(50)))));

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final TransformObserver observer = new TransformObserver(
            ObservationRegistry.NOOP, registry, WorkerMedia.IMAGE);

    @AfterEach
    void clearMdc() {
        MDC.clear();
    }

    @Test
    void countsTheTransformAndClearsTheMdcScope() {
        var result = observer.observe(COMMAND, () -> {
            assertThat(MDC.get("upload.id")).isEqualTo(JOB.uploadId().value().toString());
            assertThat(MDC.get("media.kind")).isEqualTo("image");
            assertThat(MDC.get("transformation.name")).isEqualTo("incoming");
            return "done";
        });

        assertThat(result).isEqualTo("done");
        assertThat(registry.get("media.transform.started").tag("media.kind", "image").counter().count())
                .isEqualTo(1.0);
        assertThat(registry.get("media.transform.completed").tag("media.kind", "image").counter().count())
                .isEqualTo(1.0);
        assertThat(MDC.getCopyOfContextMap()).isNullOrEmpty();
    }

    @Test
    void countsAnInvalidTransformFailureWithTheBoundedReason() {
        assertThatThrownBy(() -> observer.observe(COMMAND, () -> {
            throw new IllegalArgumentException("unsupported format");
        })).isInstanceOf(IllegalArgumentException.class);

        assertThat(registry.get("media.transform.failed")
                .tag("media.kind", "image").tag("reason", "invalid").counter().count()).isEqualTo(1.0);
        assertThat(MDC.getCopyOfContextMap()).isNullOrEmpty();
    }

    @Test
    void countsASaturatedWorkerAsBusy() {
        assertThatThrownBy(() -> observer.observe(COMMAND, () -> {
            throw new WorkerBusyException("no slot");
        })).isInstanceOf(WorkerBusyException.class);

        assertThat(registry.get("media.transform.failed")
                .tag("media.kind", "image").tag("reason", "busy").counter().count()).isEqualTo(1.0);
    }
}
