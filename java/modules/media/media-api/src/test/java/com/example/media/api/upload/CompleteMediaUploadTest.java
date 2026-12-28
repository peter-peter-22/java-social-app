package com.example.media.api.upload;

import com.example.media.contract.asset.*;
import com.example.media.contract.object.ObjectMove;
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
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.observation.ObservationRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mockito;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.*;

class CompleteMediaUploadTest {
    private final UploadRegistry uploadRegistry = mock();
    private final AssetStore assetStore = mock();
    private final TransformationCatalog transformationCatalog = mock();
    private final ObjectStore objectStore = mock();
    private final SocialOutcomeWebhook webhook = mock();
    private final MediaUploadMetrics metrics = new MediaUploadMetrics(new SimpleMeterRegistry());
    private final CompleteMediaUpload useCase = new CompleteMediaUpload(
            uploadRegistry, assetStore, transformationCatalog, objectStore,
            new TransactionTemplate(mock(PlatformTransactionManager.class)), webhook,
            metrics, ObservationRegistry.NOOP);

    private static final UploadId UPLOAD_ID = UploadId.generate();
    private static final AssetPlacement STAGING = new AssetPlacement("eu-west", "staging");
    private static final AssetPlacement HOME = new AssetPlacement("eu-west", "media");
    private static final AssetId ORIGINAL_ID = AssetId.generate();
    private static final AssetId EAGER_ID = AssetId.generate();
    private static final AssetId INCOMING_ID = AssetId.generate();
    private static final OriginalFile ORIGINAL_FILE =
            new OriginalFile(AssetDeliveryProtocol.IMAGE, "image/jpeg", "jpg", "original.jpg", 3);
    private static final NamedTransformation PROFILE = new NamedTransformation(
            new NamedTransformationId(UUID.randomUUID()), "profile",
            new ImageTransformationSpec(null, null, null, new ImageEncoding.Webp(100)),
            new TransformationVersionId(UUID.randomUUID()));
    private static final NamedTransformation OPTIMIZE = new NamedTransformation(
            new NamedTransformationId(UUID.randomUUID()), "optimize",
            new ImageTransformationSpec(null, null, null, new ImageEncoding.Webp(50)),
            new TransformationVersionId(UUID.randomUUID()));

    @BeforeEach
    void stubPlacements() {
        when(objectStore.stagingPlacement()).thenReturn(STAGING);
        when(objectStore.homePlacement()).thenReturn(HOME);
    }

    @Test
    void completesAnOriginalWithoutMetadataOrVariants() {
        var job = job(List.of(), null, true);
        var upload = upload(ORIGINAL_ID);
        when(uploadRegistry.registerUpload(any())).thenReturn(upload);

        var done = useCase.completeOriginal(job);

        assertThat(done).isSameAs(upload);
        var assets = ArgumentCaptor.forClass(NewAsset.class);
        verify(assetStore).registerAsset(assets.capture());
        assertThat(assets.getValue()).isEqualTo(new NewAsset(
                ORIGINAL_ID, HOME, AssetDeliveryProtocol.IMAGE, "image/jpeg", "original.jpg", "jpg",
                false, 3, List.of("original.jpg")));
        verify(assetStore, never()).findAsset(any(), any());
        verify(objectStore).promote(List.of(new ObjectMove(
                STAGING.prefixOf(ORIGINAL_ID).resolve("original.jpg"),
                HOME.prefixOf(ORIGINAL_ID).resolve("original.jpg"))));
        verify(assetStore).setStatus("eu-west", List.of(ORIGINAL_ID), AssetStatus.FINALIZING, AssetStatus.READY);
        verify(uploadRegistry).registerUpload(new NewUpload(UPLOAD_ID, "eu-west", ORIGINAL_ID, UploadVisibility.PUBLIC));
        verify(webhook).success(job, null);
    }

    /** The finalize is tx1 (register FINALIZING) -> promote -> tx2 (READY + upload + variants) -> webhook. */
    @Test
    void theFinalizeOrdersTx1PromotionTx2AndTheWebhook() {
        var txManager = mock(PlatformTransactionManager.class);
        var status = mock(TransactionStatus.class);
        when(txManager.getTransaction(any(TransactionDefinition.class))).thenReturn(status);
        var orderedUseCase = new CompleteMediaUpload(
                uploadRegistry, assetStore, transformationCatalog, objectStore,
                new TransactionTemplate(txManager), webhook, metrics, ObservationRegistry.NOOP);
        var job = job(List.of(), null, true);
        when(uploadRegistry.registerUpload(any())).thenReturn(upload(ORIGINAL_ID));

        orderedUseCase.completeOriginal(job);

        InOrder order = Mockito.inOrder(txManager, assetStore, objectStore, uploadRegistry, webhook);
        order.verify(txManager).getTransaction(any(TransactionDefinition.class));
        order.verify(assetStore).registerAsset(any());
        order.verify(txManager).commit(status);
        order.verify(objectStore).promote(anyList());
        order.verify(txManager).getTransaction(any(TransactionDefinition.class));
        order.verify(uploadRegistry).registerUpload(any());
        order.verify(assetStore).setStatus(eq("eu-west"), any(), eq(AssetStatus.FINALIZING), eq(AssetStatus.READY));
        order.verify(uploadRegistry).registerVariants(eq("eu-west"), anyList());
        order.verify(txManager).commit(status);
        order.verify(webhook).success(job, null);
    }

    @Test
    void completesWithAnEagerOutputAndPinsTheVariant() {
        var job = job(List.of("profile"), null, false);
        when(transformationCatalog.resolveAll(List.of("profile"))).thenReturn(List.of(PROFILE));
        var output = new CompletedImageOutput(
                EAGER_ID, STAGING.prefixOf(EAGER_ID), "profile.webp", List.of("profile.webp"),
                20, "image/webp", new ImageMetadata(50, 50));
        var upload = upload(ORIGINAL_ID);
        when(uploadRegistry.registerUpload(any())).thenReturn(upload);

        useCase.complete(job, new ImageTransformResult(job, List.of(output), null));

        var assets = ArgumentCaptor.forClass(NewAsset.class);
        verify(assetStore, times(2)).registerAsset(assets.capture());
        assertThat(assets.getAllValues()).containsExactly(
                new NewAsset(ORIGINAL_ID, HOME, AssetDeliveryProtocol.IMAGE, "image/jpeg",
                        "original.jpg", "jpg", false, 3, List.of("original.jpg")),
                new NewAsset(EAGER_ID, HOME, AssetDeliveryProtocol.IMAGE, "image/webp",
                        "profile.webp", "webp", false, 20, List.of("profile.webp")));
        verify(assetStore).setImageMetadata("eu-west", EAGER_ID, new ImageMetadata(50, 50));
        verify(objectStore).promote(List.of(
                new ObjectMove(STAGING.prefixOf(ORIGINAL_ID).resolve("original.jpg"),
                        HOME.prefixOf(ORIGINAL_ID).resolve("original.jpg")),
                new ObjectMove(STAGING.prefixOf(EAGER_ID).resolve("profile.webp"),
                        HOME.prefixOf(EAGER_ID).resolve("profile.webp"))));
        verify(assetStore).setStatus("eu-west", List.of(ORIGINAL_ID, EAGER_ID), AssetStatus.FINALIZING, AssetStatus.READY);
        verify(uploadRegistry).registerVariants("eu-west", List.of(new NewVariant(
                new VariantId(upload.id(), PROFILE.id()), PROFILE.currentVersionId(), EAGER_ID)));
        verify(webhook, never()).success(any(), any());
    }

    @Test
    void anIncomingOutputReplacesTheOriginalAndDropsItsStagingObject() {
        var job = job(List.of("profile"), "optimize", false);
        when(transformationCatalog.resolveAll(List.of("optimize"))).thenReturn(List.of(OPTIMIZE));
        when(transformationCatalog.resolveAll(List.of("profile"))).thenReturn(List.of(PROFILE));
        var incoming = new CompletedImageOutput(
                INCOMING_ID, STAGING.prefixOf(INCOMING_ID), "original.webp", List.of("original.webp"),
                10, "image/webp", new ImageMetadata(100, 100));
        var eager = new CompletedImageOutput(
                EAGER_ID, STAGING.prefixOf(EAGER_ID), "profile.webp", List.of("profile.webp"),
                20, "image/webp", new ImageMetadata(50, 50));
        var upload = new Upload(UPLOAD_ID, "eu-west", INCOMING_ID, UploadVisibility.PUBLIC,
                OPTIMIZE.currentVersionId(), Instant.now());
        when(uploadRegistry.registerUpload(any())).thenReturn(upload);

        useCase.complete(job, new ImageTransformResult(job, List.of(incoming, eager), new ImageMetadata(400, 300)));

        var assets = ArgumentCaptor.forClass(NewAsset.class);
        verify(assetStore, times(2)).registerAsset(assets.capture());
        assertThat(assets.getAllValues()).extracting(NewAsset::id).containsExactly(INCOMING_ID, EAGER_ID);
        assertThat(assets.getAllValues()).allSatisfy(asset -> assertThat(asset.placement()).isEqualTo(HOME));
        verify(assetStore, never()).registerAsset(argThat(asset -> asset.id().equals(ORIGINAL_ID)));
        verify(assetStore).setImageMetadata("eu-west", INCOMING_ID, new ImageMetadata(100, 100));
        verify(assetStore).setImageMetadata("eu-west", EAGER_ID, new ImageMetadata(50, 50));
        verify(assetStore, never()).setImageMetadata(eq("eu-west"), eq(ORIGINAL_ID), any());
        verify(objectStore).promote(List.of(
                new ObjectMove(STAGING.prefixOf(INCOMING_ID).resolve("original.webp"),
                        HOME.prefixOf(INCOMING_ID).resolve("original.webp")),
                new ObjectMove(STAGING.prefixOf(EAGER_ID).resolve("profile.webp"),
                        HOME.prefixOf(EAGER_ID).resolve("profile.webp"))));
        verify(uploadRegistry).registerUpload(new NewUpload(
                UPLOAD_ID, "eu-west", INCOMING_ID, UploadVisibility.PUBLIC, OPTIMIZE.currentVersionId()));
        verify(assetStore).setStatus("eu-west", List.of(INCOMING_ID, EAGER_ID), AssetStatus.FINALIZING, AssetStatus.READY);
        verify(uploadRegistry).registerVariants("eu-west", List.of(new NewVariant(
                new VariantId(upload.id(), PROFILE.id()), PROFILE.currentVersionId(), EAGER_ID)));
    }

    @Test
    void attachesTheSourceMetadataToTheKeptOriginal() {
        var job = job(List.of(), null, false);
        when(uploadRegistry.registerUpload(any())).thenReturn(upload(ORIGINAL_ID));

        useCase.complete(job, new ImageTransformResult(job, List.of(), new ImageMetadata(400, 300)));

        verify(assetStore).setImageMetadata("eu-west", ORIGINAL_ID, new ImageMetadata(400, 300));
    }

    /**
     * A duplicate completion loses the upload primary-key insert in tx2: the losing status and
     * variant writes roll back, and the winner upload is returned idempotently. The loser's tx1
     * assets stay FINALIZING for the cleanup, and the winner already sent the webhook.
     */
    @Test
    void duplicateCompletionReturnsTheExistingUploadAfterThePrimaryKeyCollision() {
        var job = job(List.of("profile"), null, true);
        when(transformationCatalog.resolveAll(List.of("profile"))).thenReturn(List.of(PROFILE));
        var output = new CompletedImageOutput(
                EAGER_ID, STAGING.prefixOf(EAGER_ID), "profile.webp", List.of("profile.webp"),
                20, "image/webp", new ImageMetadata(50, 50));
        var upload = upload(ORIGINAL_ID);
        when(uploadRegistry.registerUpload(any()))
                .thenThrow(new UploadIdTakenException("an upload already exists"));
        when(uploadRegistry.findUpload(UPLOAD_ID)).thenReturn(Optional.of(upload));

        var done = useCase.complete(job, new ImageTransformResult(job, List.of(output), null));

        assertThat(done).isSameAs(upload);
        // The losing tx1 registration and promotion ran; the losing tx2 wrote nothing and did not
        // notify the webhook over the winner.
        verify(assetStore, times(2)).registerAsset(any());
        verify(objectStore).promote(anyList());
        verify(uploadRegistry).registerUpload(new NewUpload(UPLOAD_ID, "eu-west", ORIGINAL_ID, UploadVisibility.PUBLIC));
        verify(assetStore, never()).setStatus(any(), any(), any(), any());
        verify(uploadRegistry, never()).registerVariants(any(), any());
        verify(webhook, never()).success(any(), any());
    }

    /** A failed promotion leaves the committed tx1 rows FINALIZING; the cleanup removes them. */
    @Test
    void promotionFailureLeavesFinalizingRowsAndWritesNoUpload() {
        var job = job(List.of(), null, false);
        doThrow(new RuntimeException("copy failed")).when(objectStore).promote(anyList());

        assertThatThrownBy(() -> useCase.completeOriginal(job))
                .isInstanceOf(RuntimeException.class)
                .hasMessage("copy failed");

        verify(assetStore).registerAsset(any());
        verify(uploadRegistry, never()).registerUpload(any());
        verify(assetStore, never()).setStatus(any(), any(), any(), any());
        verify(webhook, never()).success(any(), any());
    }

    /** The success webhook is a post-commit notification and cannot unpublish the upload. */
    @Test
    void aRejectedSuccessWebhookLeavesTheCommittedUploadPublished() {
        var job = job(List.of(), null, true);
        var upload = upload(ORIGINAL_ID);
        when(uploadRegistry.registerUpload(any())).thenReturn(upload);
        doThrow(new UploadOutcomeWebhookException("rejected", new RuntimeException()))
                .when(webhook).success(job, null);

        var done = useCase.completeOriginal(job);

        assertThat(done).isSameAs(upload);
        InOrder order = Mockito.inOrder(uploadRegistry, assetStore, webhook);
        order.verify(uploadRegistry).registerUpload(any());
        order.verify(assetStore).setStatus("eu-west", List.of(ORIGINAL_ID), AssetStatus.FINALIZING, AssetStatus.READY);
        order.verify(webhook).success(job, null);
    }

    @Test
    void rejectsAResultForADifferentJob() {
        var job = job(List.of(), null, false);
        var other = new UploadJobContext(UploadId.generate(), AssetId.generate(), ORIGINAL_FILE,
                List.of(), null, UploadVisibility.PUBLIC, false);

        assertThatThrownBy(() -> useCase.complete(job, new ImageTransformResult(other, List.of(), null)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsAWorkerResultThatDoesNotUseTheStagingPlacement() {
        var job = job(List.of("profile"), null, false);
        when(transformationCatalog.resolveAll(List.of("profile"))).thenReturn(List.of(PROFILE));
        var output = new CompletedImageOutput(
                EAGER_ID, HOME.prefixOf(EAGER_ID), "profile.webp", List.of("profile.webp"),
                20, "image/webp", new ImageMetadata(50, 50));

        assertThatThrownBy(() -> useCase.complete(job, new ImageTransformResult(job, List.of(output), null)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("unexpected prefix");
        verifyNoInteractions(assetStore, uploadRegistry);
        verify(objectStore, never()).promote(anyList());
    }

    private static UploadJobContext job(List<String> eager, String incoming, boolean webhook) {
        return new UploadJobContext(UPLOAD_ID, ORIGINAL_ID, ORIGINAL_FILE, eager, incoming,
                UploadVisibility.PUBLIC, webhook);
    }

    private static Upload upload(AssetId assetId) {
        return new Upload(UPLOAD_ID, "eu-west", assetId, UploadVisibility.PUBLIC, Instant.now());
    }
}
