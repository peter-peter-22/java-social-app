package com.example.media.api.upload;

import com.example.media.api.security.UploadPermissionValidator;
import com.example.media.contract.port.AsyncVideoTransformer;
import com.example.media.contract.port.ObjectStore;
import com.example.media.contract.port.TransformationCatalog;
import com.example.media.contract.port.VideoTransformer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.observation.ObservationRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.util.unit.DataSize;

import java.io.ByteArrayInputStream;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class StartVideoUploadTest {
    private static final UploadIntakeProperties INTAKE = new UploadIntakeProperties(
            DataSize.ofMegabytes(250), DataSize.ofMegabytes(260), DataSize.ofMegabytes(1));
    private final TransformationCatalog transformationCatalog = mock();
    private final ObjectStore objectStore = mock();
    private final VideoTransformer videoTransformer = mock();
    private final AsyncVideoTransformer asyncVideoTransformer = mock();
    private final CompleteMediaUpload completeMediaUpload = mock();
    private final FailMediaUpload failMediaUpload = mock();
    private final UploadPermissionValidator uploadPermissionValidator = mock();
    private final StartVideoUpload useCase = new StartVideoUpload(
            transformationCatalog, videoTransformer, asyncVideoTransformer,
            completeMediaUpload, failMediaUpload,
            new UploadPreparation(objectStore, uploadPermissionValidator, INTAKE),
            Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC),
            new MediaUploadMetrics(new SimpleMeterRegistry()), ObservationRegistry.NOOP);

    @Test
    void rejectsAnUnsupportedVideoTypeBeforeAnythingIsWritten() {
        assertThatThrownBy(() -> useCase.start(
                request("avi"), new ByteArrayInputStream(new byte[3]), 3, "video/x-msvideo"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("not supported");

        verifyNoCalls();
    }

    @Test
    void rejectsAVideoWhoseExtensionDoesNotMatchItsContentType() {
        assertThatThrownBy(() -> useCase.start(
                request("mp4"), new ByteArrayInputStream(new byte[3]), 3, "video/quicktime"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("not supported");

        verifyNoCalls();
    }

    @Test
    void rejectsAVideoWithoutAnIncomingTransformationBeforeAnythingIsWritten() {
        assertThatThrownBy(() -> useCase.start(
                request("mp4"), new ByteArrayInputStream(new byte[3]), 3, "video/mp4"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("incoming transformation is required");

        verifyNoCalls();
    }

    private void verifyNoCalls() {
        verifyNoInteractions(transformationCatalog, objectStore,
                videoTransformer, asyncVideoTransformer, uploadPermissionValidator,
                completeMediaUpload, failMediaUpload);
    }

    private static StartMediaUpload.Request request(String extension) {
        return new StartMediaUpload.Request(null, extension, null, null, null, null, null);
    }
}
