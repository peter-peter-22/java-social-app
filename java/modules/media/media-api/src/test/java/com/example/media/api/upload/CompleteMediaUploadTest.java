package com.example.media.api.upload;

import com.example.media.contract.asset.*;
import com.example.media.contract.object.ObjectPrefix;
import com.example.media.contract.port.AssetStore;
import com.example.media.contract.port.ObjectStore;
import com.example.media.contract.port.TransformationCatalog;
import com.example.media.contract.port.UploadRegistry;
import com.example.media.contract.transformation.*;
import com.example.media.contract.upload.*;
import com.example.media.contract.variant.NewVariant;
import com.example.media.contract.variant.VariantId;
import com.example.media.contract.worker.CompletedImageOutput;
import com.example.media.contract.worker.ImageTransformResult;
import com.example.media.contract.worker.OriginalFile;
import com.example.media.contract.worker.UploadJobContext;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.mockito.Mockito;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class CompleteMediaUploadTest {
    private final UploadRegistry uploadRegistry = mock();
    private final AssetStore assetStore = mock();
    private final TransformationCatalog transformationCatalog = mock();
    private final ObjectStore objectStore = mock();
    private final SocialOutcomeWebhook webhook = mock();
    private final CompleteMediaUpload useCase = new CompleteMediaUpload(
            uploadRegistry, assetStore, transformationCatalog, objectStore,
            new TransactionTemplate(mock(PlatformTransactionManager.class)), webhook);

    private static final UploadId UPLOAD_ID = UploadId.generate();
    private static final AssetPlacement PLACEMENT = new AssetPlacement("eu-west", "uploads");
    private static final AssetId ORIGINAL_ID = AssetId.generate();
    private static final AssetId EAGER_ID = AssetId.generate();
    private static final OriginalFile ORIGINAL_FILE =
            new OriginalFile(AssetDeliveryProtocol.IMAGE, "image/jpeg", "jpg", "original.jpg", 3);
    private static final NamedTransformation PROFILE = new NamedTransformation(
            new NamedTransformationId(UUID.randomUUID()), "profile",
            new ImageTransformationSpec(null, null, null, new ImageEncoding.Webp(100)),
            new TransformationVersionId(UUID.randomUUID()));

    @Test
    void completesAnOriginalWithoutMetadataOrVariants() {
        var job = job(List.of(), null, true);
        stubOriginal();
        var upload = upload(ORIGINAL_ID);
        when(uploadRegistry.registerUpload(any())).thenReturn(upload);

        var done = useCase.completeOriginal(job);

        assertThat(done).isSameAs(upload);
        verify(webhook).success(job, null);
        verify(assetStore).setStatus(List.of(ORIGINAL_ID), AssetStatus.FINALIZING, AssetStatus.READY);
        verify(uploadRegistry).registerUpload(new NewUpload(UPLOAD_ID, ORIGINAL_ID, UploadVisibility.PUBLIC));
    }

    @Test
    void theUploadIdInsertComesBeforeTheStatusUpdate() {
        var job = job(List.of(), null, false);
        stubOriginal();
        var upload = upload(ORIGINAL_ID);
        when(uploadRegistry.registerUpload(any())).thenReturn(upload);

        useCase.completeOriginal(job);

        InOrder order = Mockito.inOrder(uploadRegistry, assetStore);
        order.verify(uploadRegistry).registerUpload(new NewUpload(UPLOAD_ID, ORIGINAL_ID, UploadVisibility.PUBLIC));
        order.verify(assetStore).setStatus(List.of(ORIGINAL_ID), AssetStatus.FINALIZING, AssetStatus.READY);
    }

    @Test
    void completesWithAnEagerOutputAndPinsTheVariant() {
        var job = job(List.of("profile"), null, false);
        stubOriginal();
        when(transformationCatalog.resolveAll(List.of("profile"))).thenReturn(List.of(PROFILE));
        var output = new CompletedImageOutput(
                EAGER_ID, prefix(EAGER_ID), "profile.webp", List.of("profile.webp"),
                20, "image/webp", new ImageMetadata(50, 50));
        var upload = upload(ORIGINAL_ID);
        when(uploadRegistry.registerUpload(any())).thenReturn(upload);

        useCase.complete(job, new ImageTransformResult(job, List.of(output), null));

        verify(assetStore).setStatus(List.of(ORIGINAL_ID, EAGER_ID), AssetStatus.FINALIZING, AssetStatus.READY);
        verify(uploadRegistry).registerVariants(List.of(new NewVariant(
                new VariantId(upload.id(), PROFILE.id()), PROFILE.currentVersionId(), EAGER_ID)));
        verify(webhook, never()).success(any(), any());
    }

    /**
     * A duplicate completion loses the upload primary-key insert: the losing transaction rolls the
     * status update and variants back, and the existing upload is returned idempotently.
     */
    @Test
    void duplicateCompletionReturnsTheExistingUploadAfterThePrimaryKeyCollision() {
        var job = job(List.of("profile"), null, false);
        stubOriginal();
        when(transformationCatalog.resolveAll(List.of("profile"))).thenReturn(List.of(PROFILE));
        var output = new CompletedImageOutput(
                EAGER_ID, prefix(EAGER_ID), "profile.webp", List.of("profile.webp"),
                20, "image/webp", new ImageMetadata(50, 50));
        var upload = upload(ORIGINAL_ID);
        when(uploadRegistry.registerUpload(any()))
                .thenThrow(new UploadIdTakenException("an upload already exists"));
        when(uploadRegistry.findUpload(UPLOAD_ID)).thenReturn(Optional.of(upload));

        var done = useCase.complete(job, new ImageTransformResult(job, List.of(output), null));

        assertThat(done).isSameAs(upload);
        verify(uploadRegistry).registerUpload(new NewUpload(UPLOAD_ID, ORIGINAL_ID, UploadVisibility.PUBLIC));
        verify(assetStore, never()).setStatus(any(), any(), any());
        verify(uploadRegistry, never()).registerVariants(any());
    }

    @Test
    void aRejectedSuccessWebhookFailsTheUploadBeforeFinalize() {
        var job = job(List.of(), null, true);
        stubOriginal();
        doThrow(new UploadOutcomeWebhookException("rejected", new RuntimeException())).when(webhook).success(job, null);

        assertThatThrownBy(() -> useCase.completeOriginal(job))
                .isInstanceOf(UploadOutcomeWebhookException.class);
        verify(uploadRegistry, never()).registerUpload(any());
    }

    @Test
    void rejectsAResultForADifferentJob() {
        var job = job(List.of(), null, false);
        var other = new UploadJobContext(UploadId.generate(), AssetId.generate(), ORIGINAL_FILE,
                List.of(), null, UploadVisibility.PUBLIC, false);

        assertThatThrownBy(() -> useCase.complete(job, new ImageTransformResult(other, List.of(), null)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static UploadJobContext job(List<String> eager, String incoming, boolean webhook) {
        return new UploadJobContext(UPLOAD_ID, ORIGINAL_ID, ORIGINAL_FILE, eager, incoming,
                UploadVisibility.PUBLIC, webhook);
    }

    private void stubOriginal() {
        when(objectStore.homePlacement()).thenReturn(PLACEMENT);
        when(assetStore.findAsset(ORIGINAL_ID)).thenReturn(Optional.of(new Asset(
                ORIGINAL_ID, PLACEMENT, AssetStatus.FINALIZING, AssetDeliveryProtocol.IMAGE,
                "image/jpeg", "original.jpg", "jpg", false, 3, List.of("original.jpg"), null, null, Instant.now())));
    }

    private static Upload upload(AssetId assetId) {
        return new Upload(UPLOAD_ID, assetId, UploadVisibility.PUBLIC, Instant.now());
    }

    private static ObjectPrefix prefix(AssetId id) {
        return PLACEMENT.prefixOf(id);
    }
}
