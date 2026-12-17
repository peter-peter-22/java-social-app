package com.example.media.api.upload;

import com.example.media.contract.asset.*;
import com.example.media.contract.object.ObjectLifetime;
import com.example.media.contract.object.ObjectPrefix;
import com.example.media.contract.object.ObjectRef;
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
import com.example.media.contract.worker.UploadJobContext;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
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

    private static final UploadKey KEY = new UploadKey("cover");
    private static final AssetPlacement PLACEMENT = new AssetPlacement("eu-west", "uploads");
    private static final AssetId ORIGINAL_ID = AssetId.generate();
    private static final AssetId EAGER_ID = AssetId.generate();
    private static final UploadPermissionId PERMISSION_ID = new UploadPermissionId(UUID.randomUUID());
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
        verify(uploadRegistry).registerUpload(new NewUpload(KEY, ORIGINAL_ID, UploadVisibility.PUBLIC, PERMISSION_ID));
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

    @Test
    void duplicateCompletionReturnsTheExistingUpload() {
        var job = job(List.of("profile"), null, false);
        var upload = upload(ORIGINAL_ID);
        when(uploadRegistry.findUpload(KEY)).thenReturn(Optional.of(upload));

        var done = useCase.complete(job, new ImageTransformResult(job, List.of(), null));

        assertThat(done).isSameAs(upload);
        verifyNoInteractions(assetStore, objectStore, transformationCatalog, webhook);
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
        var other = new UploadJobContext(AssetId.generate(), KEY, List.of(), null,
                UploadVisibility.PUBLIC, null, false);

        assertThatThrownBy(() -> useCase.complete(job, new ImageTransformResult(other, List.of(), null)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static UploadJobContext job(List<String> eager, String incoming, boolean webhook) {
        return new UploadJobContext(ORIGINAL_ID, KEY, eager, incoming, UploadVisibility.PUBLIC,
                webhook ? PERMISSION_ID : null, webhook);
    }

    private void stubOriginal() {
        when(objectStore.homePlacement()).thenReturn(PLACEMENT);
        when(assetStore.findAsset(ORIGINAL_ID)).thenReturn(Optional.of(new Asset(
                ORIGINAL_ID, PLACEMENT, AssetStatus.FINALIZING, AssetDeliveryProtocol.IMAGE,
                "image/jpeg", "original.jpg", "jpg", false, 3, List.of("original.jpg"), null, null, Instant.now())));
    }

    private static Upload upload(AssetId assetId) {
        return new Upload(new UploadId(UUID.randomUUID()), KEY, assetId, UploadVisibility.PUBLIC, Instant.now());
    }

    private static ObjectPrefix prefix(AssetId id) {
        return PLACEMENT.prefixOf(id);
    }
}
