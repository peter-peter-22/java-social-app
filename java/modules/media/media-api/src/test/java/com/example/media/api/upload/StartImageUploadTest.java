package com.example.media.api.upload;

import com.example.media.api.security.UploadPermissionValidator;
import com.example.media.contract.asset.AssetDeliveryProtocol;
import com.example.media.contract.asset.AssetId;
import com.example.media.contract.asset.AssetPlacement;
import com.example.media.contract.asset.NewAsset;
import com.example.media.contract.port.*;
import com.example.media.contract.transformation.*;
import com.example.media.contract.upload.*;
import com.example.media.contract.worker.ImageTransformCommand;
import com.example.media.contract.worker.ImageTransformResult;
import com.example.media.contract.worker.OriginalFile;
import com.example.media.contract.worker.UploadJobContext;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.ByteArrayInputStream;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class StartImageUploadTest {
    private static final Instant NOW = Instant.parse("2026-11-25T12:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private final AssetStore assetStore = mock();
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
            new UploadPreparation(assetStore, objectStore, uploadPermissionValidator,
                    new TransactionTemplate(mock(PlatformTransactionManager.class))), CLOCK);

    private static final UploadId UPLOAD_ID = UploadId.generate();
    private static final AssetPlacement PLACEMENT = new AssetPlacement("eu-west", "uploads");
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
        when(objectStore.homePlacement()).thenReturn(PLACEMENT);
        when(transformationCatalog.resolve("optimize")).thenReturn(OPTIMIZE);
        when(transformationCatalog.resolve("profile")).thenReturn(PROFILE);
        var upload = new Upload(UPLOAD_ID, AssetId.generate(), UploadVisibility.PUBLIC, NOW);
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
        assertThat(jobCaptor.getValue().uploadId()).isNotNull();
        assertThat(jobCaptor.getValue().originalFile()).isEqualTo(ORIGINAL_FILE);
        assertThat(jobCaptor.getValue().eagerTransformationNames()).containsExactly("profile");
        assertThat(jobCaptor.getValue().incomingTransformationName()).isEqualTo("optimize");
        var command = ArgumentCaptor.forClass(ImageTransformCommand.class);
        verify(imageTransformer).transform(command.capture());
        assertThat(command.getValue().job()).isEqualTo(jobCaptor.getValue());
        assertThat(command.getValue().outputs()).hasSize(2);
        var newAsset = ArgumentCaptor.forClass(NewAsset.class);
        verify(assetStore).registerAsset(newAsset.capture());
        assertThat(command.getValue().source().key())
                .isEqualTo(newAsset.getValue().id().value() + "/original_jpg");
    }

    @Test
    void asyncPublishesTheContextAndReportsAcceptanceTime() {
        when(objectStore.homePlacement()).thenReturn(PLACEMENT);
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
        verify(failMediaUpload, never()).fail(any());
    }

    @Test
    void marksTheJobFailedWhenTheAsyncPublishFails() {
        when(objectStore.homePlacement()).thenReturn(PLACEMENT);
        when(transformationCatalog.resolve("optimize")).thenReturn(OPTIMIZE);
        doThrow(new IllegalStateException("broker down")).when(asyncImageTransformer).transformAsync(any());

        assertThatThrownBy(() -> useCase.start(
                new StartMediaUpload.Request(null, "jpg", null, null, null, "optimize", true),
                new ByteArrayInputStream(new byte[3]), 3, "image/jpeg"))
                .isInstanceOf(IllegalStateException.class);

        verify(failMediaUpload).fail(any());
    }

    @Test
    void withoutTransformationsSkipsTheWorker() {
        when(objectStore.homePlacement()).thenReturn(PLACEMENT);
        var upload = new Upload(UPLOAD_ID, AssetId.generate(), UploadVisibility.PUBLIC, NOW);
        when(completeMediaUpload.completeOriginal(any())).thenReturn(upload);

        var started = useCase.start(
                new StartMediaUpload.Request(null, "jpg", null, null, null, null, null),
                new ByteArrayInputStream(new byte[3]), 3, "image/jpeg");

        assertThat(started.upload()).isSameAs(upload);
        verifyNoInteractions(imageTransformer, asyncImageTransformer);
        verify(completeMediaUpload).completeOriginal(any());
    }

    @Test
    void usesTheUploadIdVisibilityAndWebhookOfTheConsumedPermission() {
        when(objectStore.homePlacement()).thenReturn(PLACEMENT);
        var permission = new UploadPermission(UPLOAD_ID, "jpg", "image/jpeg", 1024L,
                List.of(), null, UploadVisibility.PRIVATE, NOW.plusSeconds(600), 1, true);
        when(uploadPermissionValidator.consume(eq("up3_token"), any())).thenReturn(permission);
        var upload = new Upload(UPLOAD_ID, AssetId.generate(), UploadVisibility.PRIVATE, NOW);
        when(completeMediaUpload.completeOriginal(any())).thenReturn(upload);

        useCase.start(new StartMediaUpload.Request("up3_token", "jpg", null, null, null, null, null),
                new ByteArrayInputStream(new byte[3]), 3, "image/jpeg");

        var job = ArgumentCaptor.forClass(UploadJobContext.class);
        verify(completeMediaUpload).completeOriginal(job.capture());
        assertThat(job.getValue().uploadId()).isEqualTo(UPLOAD_ID);
        assertThat(job.getValue().visibility()).isEqualTo(UploadVisibility.PRIVATE);
        assertThat(job.getValue().webhookEnabled()).isTrue();
    }
}
