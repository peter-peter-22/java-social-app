package com.example.media.api.upload;

import com.example.media.api.security.UploadPermissionValidator;
import com.example.media.contract.asset.AssetDeliveryProtocol;
import com.example.media.contract.asset.AssetId;
import com.example.media.contract.asset.AssetPlacement;
import com.example.media.contract.object.ObjectAlreadyExistsException;
import com.example.media.contract.object.ObjectRef;
import com.example.media.contract.port.*;
import com.example.media.contract.transformation.*;
import com.example.media.contract.upload.*;
import com.example.media.contract.worker.ImageTransformCommand;
import com.example.media.contract.worker.ImageTransformResult;
import com.example.media.contract.worker.OriginalFile;
import com.example.media.contract.worker.UploadJobContext;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.observation.ObservationRegistry;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.util.unit.DataSize;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class StartImageUploadTest {
    private static final Instant NOW = Instant.parse("2026-11-25T12:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final UploadIntakeProperties INTAKE = new UploadIntakeProperties(
            DataSize.ofMegabytes(250), DataSize.ofMegabytes(260), DataSize.ofMegabytes(1));
    private final TransformationCatalog transformationCatalog = mock();
    private final ObjectStore objectStore = mock();
    private final ImageTransformer imageTransformer = mock();
    private final AsyncImageTransformer asyncImageTransformer = mock();
    private final CompleteMediaUpload completeMediaUpload = mock();
    private final FailMediaUpload failMediaUpload = mock();
    private final UploadPermissionValidator uploadPermissionValidator = mock();
    private final StartImageUpload useCase = new StartImageUpload(
            transformationCatalog, imageTransformer, asyncImageTransformer,
            completeMediaUpload, failMediaUpload,
            new UploadPreparation(objectStore, uploadPermissionValidator, INTAKE), CLOCK,
            new MediaUploadMetrics(new SimpleMeterRegistry()), ObservationRegistry.NOOP);

    private static final UploadId UPLOAD_ID = UploadId.generate();
    private static final AssetPlacement STAGING = new AssetPlacement("eu-west", "staging");
    private static final OriginalFile ORIGINAL_FILE =
            new OriginalFile(AssetDeliveryProtocol.IMAGE, "image/jpeg", "jpg", "original.jpg", 3);
    private static final ImageTransformationSpec OPTIMIZE_SPEC =
            new ImageTransformationSpec(null, null, null, new ImageEncoding.Webp(50));
    private static final NamedTransformation OPTIMIZE = new NamedTransformation(
            new NamedTransformationId(UUID.randomUUID()), "optimize", OPTIMIZE_SPEC,
            new TransformationVersionId(UUID.randomUUID()));
    private static final NamedTransformation PROFILE = new NamedTransformation(
            new NamedTransformationId(UUID.randomUUID()), "profile",
            new ImageTransformationSpec(null, null, null, new ImageEncoding.Webp(100)),
            new TransformationVersionId(UUID.randomUUID()));

    @Test
    void runsTheBlockingUploadAndFinalizes() {
        when(objectStore.stagingPlacement()).thenReturn(STAGING);
        when(transformationCatalog.resolve("optimize")).thenReturn(OPTIMIZE);
        when(transformationCatalog.resolve("profile")).thenReturn(PROFILE);
        var upload = new Upload(UPLOAD_ID, "eu-west", AssetId.generate(), UploadVisibility.PUBLIC, NOW);
        var result = new ImageTransformResult(
                new UploadJobContext(UploadId.generate(), AssetId.generate(), ORIGINAL_FILE,
                        List.of(), null, UploadVisibility.PUBLIC, false),
                List.of(), null);
        when(imageTransformer.transform(any())).thenReturn(result);
        var jobCaptor = ArgumentCaptor.forClass(UploadJobContext.class);
        when(completeMediaUpload.complete(jobCaptor.capture(), eq(result))).thenReturn(upload);

        var started = useCase.start(
                new StartMediaUpload.Request(null, "jpg", null, null,
                        List.of("profile"), "optimize", false),
                new ByteArrayInputStream(new byte[3]), 3, "image/jpeg");

        assertThat(started.upload()).isSameAs(upload);
        var job = jobCaptor.getValue();
        assertThat(job.uploadId()).isNotNull();
        assertThat(job.originalFile()).isEqualTo(ORIGINAL_FILE);
        assertThat(job.eagerTransformationNames()).containsExactly("profile");
        assertThat(job.incomingTransformationName()).isEqualTo("optimize");
        var command = ArgumentCaptor.forClass(ImageTransformCommand.class);
        verify(imageTransformer).transform(command.capture());
        assertThat(command.getValue().job()).isEqualTo(job);
        assertThat(command.getValue().outputs()).hasSize(2);
        assertThat(command.getValue().outputs())
                .allSatisfy(output -> assertThat(output.placement()).isEqualTo(STAGING));
        var expectedSource = STAGING.prefixOf(job.originalAssetId()).resolve("original.jpg");
        assertThat(command.getValue().source()).isEqualTo(expectedSource);
        var sourceRef = ArgumentCaptor.forClass(ObjectRef.class);
        verify(objectStore).put(sourceRef.capture(), any(InputStream.class), eq(3L), eq("image/jpeg"));
        assertThat(sourceRef.getValue()).isEqualTo(expectedSource);
    }

    @Test
    void asyncPublishesTheContextAndReportsAcceptanceTime() {
        when(objectStore.stagingPlacement()).thenReturn(STAGING);
        when(transformationCatalog.resolve("optimize")).thenReturn(OPTIMIZE);

        var started = useCase.start(
                new StartMediaUpload.Request(null, "jpg", null, null, null, "optimize", true),
                new ByteArrayInputStream(new byte[3]), 3, "image/jpeg");

        assertThat(started.async()).isTrue();
        assertThat(started.upload()).isNull();
        assertThat(started.acceptedAt()).isEqualTo(NOW);
        var command = ArgumentCaptor.forClass(ImageTransformCommand.class);
        verify(asyncImageTransformer).transformAsync(command.capture());
        assertThat(command.getValue().job().uploadId()).isEqualTo(started.uploadId());
        verify(completeMediaUpload, never()).complete(any(), any());
        verify(completeMediaUpload, never()).completeOriginal(any());
        verify(failMediaUpload, never()).fail(any());
    }

    @Test
    void marksTheJobFailedWhenTheAsyncPublishFails() {
        when(objectStore.stagingPlacement()).thenReturn(STAGING);
        when(transformationCatalog.resolve("optimize")).thenReturn(OPTIMIZE);
        doThrow(new IllegalStateException("broker down")).when(asyncImageTransformer).transformAsync(any());

        assertThatThrownBy(() -> useCase.start(
                new StartMediaUpload.Request(null, "jpg", null, null, null, "optimize", true),
                new ByteArrayInputStream(new byte[3]), 3, "image/jpeg"))
                .isInstanceOf(IllegalStateException.class);

        verify(failMediaUpload).fail(any());
    }

    @Test
    void rejectsAnUploadWithoutAnIncomingTransformation() {
        assertThatThrownBy(() -> useCase.start(
                new StartMediaUpload.Request(null, "jpg", null, null, null, null, null),
                new ByteArrayInputStream(new byte[3]), 3, "image/jpeg"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("incoming transformation is required");

        verifyNoInteractions(objectStore, imageTransformer, asyncImageTransformer,
                completeMediaUpload, failMediaUpload, uploadPermissionValidator);
    }

    @Test
    void usesTheUploadIdVisibilityAndWebhookOfTheConsumedPermission() {
        when(objectStore.stagingPlacement()).thenReturn(STAGING);
        when(transformationCatalog.resolve("optimize")).thenReturn(OPTIMIZE);
        var permission = new UploadPermission(UPLOAD_ID, "jpg", "image/jpeg", 1024L,
                List.of(), "optimize", UploadVisibility.PRIVATE, NOW.plusSeconds(600), 1, true);
        when(uploadPermissionValidator.consume(eq("up3_token"), any())).thenReturn(permission);

        useCase.start(new StartMediaUpload.Request("up3_token", "jpg", null, null, null, "optimize", true),
                new ByteArrayInputStream(new byte[3]), 3, "image/jpeg");

        var command = ArgumentCaptor.forClass(ImageTransformCommand.class);
        verify(asyncImageTransformer).transformAsync(command.capture());
        assertThat(command.getValue().job().uploadId()).isEqualTo(UPLOAD_ID);
        assertThat(command.getValue().job().visibility()).isEqualTo(UploadVisibility.PRIVATE);
        assertThat(command.getValue().job().webhookEnabled()).isTrue();
    }

    @Test
    void aStagingCollisionReservesAFreshOriginalAssetId() {
        when(objectStore.stagingPlacement()).thenReturn(STAGING);
        when(transformationCatalog.resolve("optimize")).thenReturn(OPTIMIZE);
        doThrow(new ObjectAlreadyExistsException("staging key exists"))
                .doNothing()
                .when(objectStore).put(any(ObjectRef.class), any(InputStream.class), anyLong(), anyString());

        useCase.start(new StartMediaUpload.Request(null, "jpg", null, null, null, "optimize", true),
                new ByteArrayInputStream(new byte[3]), 3, "image/jpeg");

        var refs = ArgumentCaptor.forClass(ObjectRef.class);
        verify(objectStore, times(2)).put(refs.capture(), any(InputStream.class), anyLong(), anyString());
        assertThat(refs.getAllValues()).hasSize(2);
        assertThat(refs.getAllValues()).doesNotHaveDuplicates();
        verify(asyncImageTransformer).transformAsync(any());
    }
}
