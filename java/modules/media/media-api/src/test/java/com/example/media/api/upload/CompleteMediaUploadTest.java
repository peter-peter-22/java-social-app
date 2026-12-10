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
import com.example.media.contract.worker.CompletedVideoOutput;
import com.example.media.contract.worker.ImageTransformResult;
import com.example.media.contract.worker.VideoTransformResult;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.dao.DataIntegrityViolationException;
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
    private final CompleteMediaUpload useCase = new CompleteMediaUpload(
            uploadRegistry, assetStore, transformationCatalog, objectStore,
            new TransactionTemplate(mock(PlatformTransactionManager.class)));

    private static final UploadKey KEY = new UploadKey("cover");
    private static final AssetPlacement PLACEMENT = new AssetPlacement("eu-west", "uploads");
    private static final AttemptId ATTEMPT_ID = new AttemptId(UUID.randomUUID());
    private static final AssetId ORIGINAL_ID = AssetId.generate();
    private static final AssetId INCOMING_ID = AssetId.generate();
    private static final AssetId EAGER_ID = AssetId.generate();
    private static final NamedTransformation PROFILE = new NamedTransformation(
            new NamedTransformationId(UUID.randomUUID()), "profile",
            new ImageTransformationSpec(null, null, null, new ImageEncoding.Webp(100)),
            new TransformationVersionId(UUID.randomUUID()));
    /** The incoming transformation of the attempt; the finalize resolves it for its protocol. */
    private static final NamedTransformation OPTIMIZE = new NamedTransformation(
            new NamedTransformationId(UUID.randomUUID()), "optimize",
            new ImageTransformationSpec(null, null, null, new ImageEncoding.Webp(50)),
            new TransformationVersionId(UUID.randomUUID()));
    private static final ImageMetadata SOURCE_METADATA = new ImageMetadata(400, 300);

    @Test
    void completesARawOriginalWithoutMetadataOrVariants() {
        stubRawAttempt(UploadAttemptStatus.PENDING, ORIGINAL_ID);
        var asset = new Asset(ORIGINAL_ID, PLACEMENT, AssetStatus.FINALIZING, AssetDeliveryProtocol.RAW,
                "application/pdf", "original.pdf", "pdf", false, 3, List.of("original.pdf"), null, null, Instant.now());
        when(assetStore.findAsset(ORIGINAL_ID)).thenReturn(Optional.of(asset));
        var upload = new Upload(new UploadId(UUID.randomUUID()), KEY, ORIGINAL_ID, UploadVisibility.PUBLIC, Instant.now());
        when(uploadRegistry.registerUpload(any())).thenReturn(upload);

        assertThat(useCase.completeOriginal(ATTEMPT_ID)).isSameAs(upload);

        var order = inOrder(objectStore, assetStore, uploadRegistry);
        order.verify(objectStore).setLifetime(List.of(asset.prefix().resolve("original.pdf")), ObjectLifetime.PERMANENT);
        order.verify(assetStore).setStatus(List.of(ORIGINAL_ID), AssetStatus.FINALIZING, AssetStatus.READY);
        order.verify(uploadRegistry).registerUpload(new NewUpload(KEY, ATTEMPT_ID, ORIGINAL_ID, UploadVisibility.PUBLIC));
        order.verify(uploadRegistry).registerVariants(List.of());
        order.verify(uploadRegistry).finishAttempt(ATTEMPT_ID, AttemptOutcome.SUCCESS);
        verify(assetStore, never()).registerAsset(any());
        verify(assetStore, never()).setImageMetadata(any(), any());
        verify(assetStore, never()).setVideoMetadata(any(), any());
        verifyNoInteractions(transformationCatalog);
    }

    @Test
    void originalCompletionIsIdempotent() {
        stubRawAttempt(UploadAttemptStatus.SUCCESS, ORIGINAL_ID);
        var upload = new Upload(new UploadId(UUID.randomUUID()), KEY, ORIGINAL_ID, UploadVisibility.PUBLIC, Instant.now());
        when(uploadRegistry.findUpload(KEY)).thenReturn(Optional.of(upload));
        assertThat(useCase.completeOriginal(ATTEMPT_ID)).isSameAs(upload);
        verifyNoInteractions(assetStore, objectStore, transformationCatalog);
    }

    @Test
    void originalCompletionRejectsPlannedTransformations() {
        stubRegistry();
        assertThatThrownBy(() -> useCase.completeOriginal(ATTEMPT_ID)).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(assetStore, objectStore);
    }

    @Test
    void originalCompletionRejectsFailedOrCleanedUpAttempts() {
        stubRawAttempt(UploadAttemptStatus.FAILED, ORIGINAL_ID);
        assertThatThrownBy(() -> useCase.completeOriginal(ATTEMPT_ID)).isInstanceOf(IllegalStateException.class);
        stubRawAttempt(UploadAttemptStatus.PENDING, null);
        assertThatThrownBy(() -> useCase.completeOriginal(ATTEMPT_ID)).isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(assetStore, objectStore, transformationCatalog);
    }

    @Test
    void originalCompletionCannotResurrectAnAssetDeletedByCleanup() {
        stubRawAttempt(UploadAttemptStatus.PENDING, ORIGINAL_ID);
        var asset = new Asset(ORIGINAL_ID, PLACEMENT, AssetStatus.DELETED, AssetDeliveryProtocol.RAW,
                "text/plain", "original.txt", "txt", false, 3, List.of("original.txt"), null, null, Instant.now());
        when(assetStore.findAsset(ORIGINAL_ID)).thenReturn(Optional.of(asset));
        doThrow(new AssetStatusConflictException("deleted"))
                .when(assetStore).setStatus(List.of(ORIGINAL_ID), AssetStatus.FINALIZING, AssetStatus.READY);
        assertThatThrownBy(() -> useCase.completeOriginal(ATTEMPT_ID)).isInstanceOf(AssetStatusConflictException.class);
        verify(uploadRegistry, never()).registerUpload(any());
        verify(uploadRegistry, never()).finishAttempt(any(), any());
    }

    private void stubRawAttempt(UploadAttemptStatus status, AssetId originalId) {
        when(uploadRegistry.findAttempt(ATTEMPT_ID)).thenReturn(Optional.of(new UploadAttempt(
                ATTEMPT_ID, KEY, originalId, List.of(), null, UploadVisibility.PUBLIC, status, Instant.now(), null)));
    }

    private void stubRegistry() {
        when(uploadRegistry.findAttempt(ATTEMPT_ID)).thenReturn(Optional.of(new UploadAttempt(
                ATTEMPT_ID, KEY, ORIGINAL_ID, List.of("profile"), "optimize",
                UploadVisibility.PUBLIC,
                UploadAttemptStatus.PENDING, Instant.now(), null)));
        when(transformationCatalog.resolveAll(List.of("profile"))).thenReturn(List.of(PROFILE));
        when(transformationCatalog.resolveAll(List.of("optimize"))).thenReturn(List.of(OPTIMIZE));
        when(objectStore.homePlacement()).thenReturn(PLACEMENT);
        when(assetStore.findAsset(ORIGINAL_ID)).thenReturn(Optional.of(new Asset(
                ORIGINAL_ID, PLACEMENT, AssetStatus.FINALIZING, AssetDeliveryProtocol.IMAGE,
                "image/jpeg", "original.jpg", "jpg", false, 3, List.of("original.jpg"),
                null, null, Instant.now())));
    }

    @Test
    void finalizesTheUploadOfAnIncomingAndAnEagerResult() {
        stubRegistry();
        var incomingOutput = new CompletedImageOutput(
                INCOMING_ID, prefix(INCOMING_ID), "original.webp", List.of("original.webp"),
                10, "image/webp", new ImageMetadata(100, 50));
        var eagerOutput = new CompletedImageOutput(
                EAGER_ID, prefix(EAGER_ID), "profile.webp", List.of("profile.webp"),
                20, "image/webp", new ImageMetadata(50, 50));
        var result = new ImageTransformResult(ATTEMPT_ID, List.of(incomingOutput, eagerOutput), SOURCE_METADATA);
        var upload = new Upload(
                new UploadId(UUID.randomUUID()), KEY, INCOMING_ID, UploadVisibility.PUBLIC, Instant.now());
        when(uploadRegistry.registerUpload(any())).thenReturn(upload);

        var done = useCase.complete(ATTEMPT_ID, result);

        assertThat(done).isSameAs(upload);

        // the result assets are registered with the worker's data and metadata
        verify(assetStore).registerAsset(argThatNewAsset(INCOMING_ID, "original.webp", List.of("original.webp"), 10));
        verify(assetStore).registerAsset(argThatNewAsset(EAGER_ID, "profile.webp", List.of("profile.webp"), 20));
        verify(assetStore).setImageMetadata(INCOMING_ID, new ImageMetadata(100, 50));
        verify(assetStore).setImageMetadata(EAGER_ID, new ImageMetadata(50, 50));
        verify(assetStore).setImageMetadata(ORIGINAL_ID, SOURCE_METADATA);

        // the kept assets finalize; the replaced original is left out
        var kept = List.of(INCOMING_ID, EAGER_ID);
        var refs = ArgumentCaptor.<List<ObjectRef>>captor();
        InOrder inOrder = inOrder(assetStore, objectStore, uploadRegistry);
        inOrder.verify(objectStore).setLifetime(refs.capture(), eq(ObjectLifetime.PERMANENT));
        assertThat(refs.getValue()).containsExactlyInAnyOrder(
                prefix(INCOMING_ID).resolve("original.webp"),
                prefix(EAGER_ID).resolve("profile.webp"));
        inOrder.verify(assetStore).setStatus(kept, AssetStatus.FINALIZING, AssetStatus.READY);
        inOrder.verify(uploadRegistry).registerUpload(new NewUpload(
                KEY, ATTEMPT_ID, INCOMING_ID, UploadVisibility.PUBLIC, OPTIMIZE.currentVersionId()));
        inOrder.verify(uploadRegistry).registerVariants(List.of(new NewVariant(
                new VariantId(upload.id(), PROFILE.id()), PROFILE.currentVersionId(), EAGER_ID)));
        inOrder.verify(uploadRegistry).finishAttempt(ATTEMPT_ID, AttemptOutcome.SUCCESS);
    }

    @Test
    void keepsTheOriginalWithoutAnIncomingResult() {
        when(uploadRegistry.findAttempt(ATTEMPT_ID)).thenReturn(Optional.of(new UploadAttempt(
                ATTEMPT_ID, KEY, ORIGINAL_ID, List.of("profile"), null,
                UploadVisibility.PUBLIC,
                UploadAttemptStatus.PENDING, Instant.now(), null)));
        when(transformationCatalog.resolveAll(List.of("profile"))).thenReturn(List.of(PROFILE));
        when(objectStore.homePlacement()).thenReturn(PLACEMENT);
        var originalAsset = new Asset(ORIGINAL_ID, PLACEMENT, AssetStatus.FINALIZING, AssetDeliveryProtocol.IMAGE,
                "image/jpeg", "original.jpg", "jpg", false, 3, List.of("original.jpg"), null, null, Instant.now());
        when(assetStore.findAsset(ORIGINAL_ID)).thenReturn(Optional.of(originalAsset));
        var eagerOutput = new CompletedImageOutput(
                EAGER_ID, prefix(EAGER_ID), "profile.webp", List.of("profile.webp"),
                20, "image/webp", new ImageMetadata(50, 50));
        var result = new ImageTransformResult(ATTEMPT_ID, List.of(eagerOutput), null);
        var upload = new Upload(
                new UploadId(UUID.randomUUID()), KEY, ORIGINAL_ID, UploadVisibility.PUBLIC, Instant.now());
        when(uploadRegistry.registerUpload(any())).thenReturn(upload);

        useCase.complete(ATTEMPT_ID, result);

        var kept = List.of(ORIGINAL_ID, EAGER_ID);
        verify(assetStore).setStatus(kept, AssetStatus.FINALIZING, AssetStatus.READY);
        verify(uploadRegistry).registerUpload(new NewUpload(KEY, ATTEMPT_ID, ORIGINAL_ID, UploadVisibility.PUBLIC));
        // the original's registered object becomes permanent along with the variant's
        var refs = ArgumentCaptor.<List<ObjectRef>>captor();
        verify(objectStore).setLifetime(refs.capture(), eq(ObjectLifetime.PERMANENT));
        assertThat(refs.getValue()).containsExactlyInAnyOrder(
                originalAsset.prefix().resolve("original.jpg"),
                prefix(EAGER_ID).resolve("profile.webp"));
    }

    @Test
    void completionIsIdempotentWhenTheAttemptAlreadySucceeded() {
        when(uploadRegistry.findAttempt(ATTEMPT_ID)).thenReturn(Optional.of(new UploadAttempt(
                ATTEMPT_ID, KEY, ORIGINAL_ID, List.of("profile"), "optimize",
                UploadVisibility.PUBLIC,
                UploadAttemptStatus.SUCCESS, Instant.now(), Instant.now())));
        var upload = new Upload(
                new UploadId(UUID.randomUUID()), KEY, ORIGINAL_ID, UploadVisibility.PUBLIC, Instant.now());
        when(uploadRegistry.findUpload(KEY)).thenReturn(Optional.of(upload));

        var done = useCase.complete(ATTEMPT_ID, new ImageTransformResult(ATTEMPT_ID, List.of(), null));

        assertThat(done).isSameAs(upload);
        verifyNoInteractions(assetStore, objectStore, transformationCatalog);
    }

    @Test
    void rejectsCompletionOfAFailedAttempt() {
        when(uploadRegistry.findAttempt(ATTEMPT_ID)).thenReturn(Optional.of(new UploadAttempt(
                ATTEMPT_ID, KEY, ORIGINAL_ID, List.of("profile"), "optimize",
                UploadVisibility.PUBLIC,
                UploadAttemptStatus.FAILED, Instant.now(), Instant.now())));

        assertThatThrownBy(() -> useCase.complete(
                ATTEMPT_ID, new ImageTransformResult(ATTEMPT_ID, List.of(), null)))
                .isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(assetStore, objectStore, transformationCatalog);
    }

    /**
     * An id the registry already knows is a collision, not a retry: the registration is an insert,
     * so the completion fails and nothing is finalized. The objects stay temporary and expire.
     */
    @Test
    void failsWhenAResultAssetIdIsAlreadyRegistered() {
        stubRegistry();
        var incomingOutput = new CompletedImageOutput(
                INCOMING_ID, prefix(INCOMING_ID), "original.webp", List.of("original.webp"),
                10, "image/webp", new ImageMetadata(100, 50));
        var eagerOutput = new CompletedImageOutput(
                EAGER_ID, prefix(EAGER_ID), "profile.webp", List.of("profile.webp"),
                20, "image/webp", new ImageMetadata(50, 50));
        var result = new ImageTransformResult(ATTEMPT_ID, List.of(incomingOutput, eagerOutput), SOURCE_METADATA);
        // The registry rejects the insert of an asset id that is already registered.
        doThrow(new DataIntegrityViolationException("stored_asset_pkey"))
                .when(assetStore).registerAsset(any());

        assertThatThrownBy(() -> useCase.complete(ATTEMPT_ID, result))
                .isInstanceOf(DataIntegrityViolationException.class);
        verify(objectStore, never()).setLifetime(any(), any());
        verify(assetStore, never()).setStatus(any(), any(), any());
        verify(uploadRegistry, never()).registerUpload(any());
        verify(uploadRegistry, never()).finishAttempt(any(), any());
    }

    @Test
    void rejectsAResultUnderAnUnexpectedPlacement() {
        when(uploadRegistry.findAttempt(ATTEMPT_ID)).thenReturn(Optional.of(new UploadAttempt(
                ATTEMPT_ID, KEY, ORIGINAL_ID, List.of("profile"), null,
                UploadVisibility.PUBLIC,
                UploadAttemptStatus.PENDING, Instant.now(), null)));
        when(transformationCatalog.resolveAll(List.of("profile"))).thenReturn(List.of(PROFILE));
        when(objectStore.homePlacement()).thenReturn(PLACEMENT);
        var id = AssetId.generate();
        var output = new CompletedImageOutput(
                id,
                new ObjectPrefix("another-region", "uploads", id.value().toString()),
                "profile.webp",
                List.of("profile.webp"),
                20,
                "image/webp",
                new ImageMetadata(50, 50));
        var result = new ImageTransformResult(ATTEMPT_ID, List.of(output), null);

        assertThatThrownBy(() -> useCase.complete(ATTEMPT_ID, result))
                .isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(assetStore);
    }

    @Test
    void missingAttemptIsNotFound() {
        when(uploadRegistry.findAttempt(ATTEMPT_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> useCase.complete(
                ATTEMPT_ID, new ImageTransformResult(ATTEMPT_ID, List.of(), null)))
                .isInstanceOf(UploadNotFoundException.class);
        verifyNoInteractions(assetStore, objectStore, transformationCatalog);
    }

    @Test
    void rejectsAResultOfAnotherAttempt() {
        stubRegistry();

        assertThatThrownBy(() -> useCase.complete(
                ATTEMPT_ID, new ImageTransformResult(new AttemptId(UUID.randomUUID()), List.of(), null)))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(assetStore, objectStore);
    }

    @Test
    void rejectsAResultWithUnexpectedOutputCount() {
        stubRegistry();

        // the attempt planned the incoming and the eager result, but the worker reported none
        assertThatThrownBy(() -> useCase.complete(
                ATTEMPT_ID, new ImageTransformResult(ATTEMPT_ID, List.of(), null)))
                .isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(assetStore, objectStore);
    }

    @Test
    void failsWhenTheObjectsCannotBeMadePermanent() {
        stubRegistry();
        // The store fails the lifetime change when an object disappeared during the upload.
        doThrow(new RuntimeException("the object disappeared")).when(objectStore)
                .setLifetime(any(), eq(ObjectLifetime.PERMANENT));
        var incomingOutput = new CompletedImageOutput(
                INCOMING_ID, prefix(INCOMING_ID), "original.webp", List.of("original.webp"),
                10, "image/webp", new ImageMetadata(100, 50));
        var eagerOutput = new CompletedImageOutput(
                EAGER_ID, prefix(EAGER_ID), "profile.webp", List.of("profile.webp"),
                20, "image/webp", new ImageMetadata(50, 50));
        var result = new ImageTransformResult(ATTEMPT_ID, List.of(incomingOutput, eagerOutput), null);

        assertThatThrownBy(() -> useCase.complete(ATTEMPT_ID, result))
                .isInstanceOf(RuntimeException.class)
                .hasMessage("the object disappeared");
        verify(assetStore, never()).setStatus(any(), any(), eq(AssetStatus.READY));
        verify(uploadRegistry, never()).registerUpload(any());
        verify(uploadRegistry, never()).finishAttempt(ATTEMPT_ID, AttemptOutcome.SUCCESS);
    }

    /** A video result registers a VIDEO asset with video metadata, on the same finalize path. */
    @Test
    void finalizesAVideoResultWithTheVideoProtocolAndMetadata() {
        var preview = new NamedTransformation(
                new NamedTransformationId(UUID.randomUUID()), "preview",
                new VideoTransformationSpec(VideoEncoding.Mp4.builder()
                        .video(VideoEncoding.VideoSettings.h264())
                        .audio(VideoEncoding.AudioSettings.aac())
                        .build()),
                new TransformationVersionId(UUID.randomUUID()));
        when(uploadRegistry.findAttempt(ATTEMPT_ID)).thenReturn(Optional.of(new UploadAttempt(
                ATTEMPT_ID, KEY, ORIGINAL_ID, List.of("preview"), null,
                UploadVisibility.PUBLIC,
                UploadAttemptStatus.PENDING, Instant.now(), null)));
        when(transformationCatalog.resolveAll(List.of("preview"))).thenReturn(List.of(preview));
        when(objectStore.homePlacement()).thenReturn(PLACEMENT);
        when(assetStore.findAsset(ORIGINAL_ID)).thenReturn(Optional.of(new Asset(
                ORIGINAL_ID, PLACEMENT, AssetStatus.FINALIZING, AssetDeliveryProtocol.VIDEO,
                "video/mp4", "original.mp4", "mp4", false, 3, List.of("original.mp4"),
                null, null, Instant.now())));
        var output = new CompletedVideoOutput(
                EAGER_ID, prefix(EAGER_ID), "result.mp4", List.of("result.mp4"),
                20, "video/mp4", new VideoMetadata(320, 240, 10_000));
        var sourceMetadata = new VideoMetadata(640, 480, 10_000);
        var result = new VideoTransformResult(ATTEMPT_ID, List.of(output), sourceMetadata);
        var upload = new Upload(
                new UploadId(UUID.randomUUID()), KEY, EAGER_ID, UploadVisibility.PUBLIC, Instant.now());
        when(uploadRegistry.registerUpload(any())).thenReturn(upload);

        useCase.complete(ATTEMPT_ID, result);

        verify(assetStore).registerAsset(org.mockito.ArgumentMatchers.argThat(asset ->
                asset.id().equals(EAGER_ID)
                        && asset.deliveryProtocol() == AssetDeliveryProtocol.VIDEO
                        && asset.contentType().equals("video/mp4")
                        && asset.entryPoint().equals("result.mp4")));
        verify(assetStore).setVideoMetadata(EAGER_ID, new VideoMetadata(320, 240, 10_000));
        verify(assetStore).setVideoMetadata(ORIGINAL_ID, sourceMetadata);
        verify(assetStore, never()).setImageMetadata(any(), any());
        verify(uploadRegistry).finishAttempt(ATTEMPT_ID, AttemptOutcome.SUCCESS);
    }

    /**
     * The periodic cleanup deletes the registration of a timed-out upload, which also clears the
     * attempt's reference to its original asset. A result that arrives after that must be refused
     * before any row is written.
     */
    @Test
    void rejectsACompletionWhoseOriginalAssetWasCleanedUp() {
        when(uploadRegistry.findAttempt(ATTEMPT_ID)).thenReturn(Optional.of(new UploadAttempt(
                ATTEMPT_ID, KEY, null, List.of("profile"), null,
                UploadVisibility.PUBLIC,
                UploadAttemptStatus.PENDING, Instant.now(), null)));
        var eagerOutput = new CompletedImageOutput(
                EAGER_ID, prefix(EAGER_ID), "profile.webp", List.of("profile.webp"),
                20, "image/webp", new ImageMetadata(50, 50));

        assertThatThrownBy(() -> useCase.complete(
                ATTEMPT_ID, new ImageTransformResult(ATTEMPT_ID, List.of(eagerOutput), null)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("cleaned up");
        verify(assetStore, never()).registerAsset(any());
        verify(objectStore, never()).setLifetime(any(), any());
        verify(uploadRegistry, never()).registerUpload(any());
    }

    /**
     * The guarded status change is the admission check of the finalize: an asset the cleanup moved to
     * DELETED (or that another finalize already made ready) cannot become ready again, so no upload
     * row is written for objects that are being deleted.
     */
    @Test
    void doesNotFinalizeAnAssetThatIsNoLongerFinalizing() {
        stubRegistry();
        var incomingOutput = new CompletedImageOutput(
                INCOMING_ID, prefix(INCOMING_ID), "original.webp", List.of("original.webp"),
                10, "image/webp", new ImageMetadata(100, 50));
        var eagerOutput = new CompletedImageOutput(
                EAGER_ID, prefix(EAGER_ID), "profile.webp", List.of("profile.webp"),
                20, "image/webp", new ImageMetadata(50, 50));
        var result = new ImageTransformResult(ATTEMPT_ID, List.of(incomingOutput, eagerOutput), null);
        // The registry's guarded update moves only assets that are still finalizing.
        doThrow(new AssetStatusConflictException("could not move every asset from FINALIZING to READY"))
                .when(assetStore).setStatus(any(), eq(AssetStatus.FINALIZING), eq(AssetStatus.READY));

        assertThatThrownBy(() -> useCase.complete(ATTEMPT_ID, result))
                .isInstanceOf(AssetStatusConflictException.class)
                .hasMessageContaining("could not move every asset");
        verify(uploadRegistry, never()).registerUpload(any());
        verify(uploadRegistry, never()).finishAttempt(any(), any());
    }

    private static ObjectPrefix prefix(AssetId id) {
        return new ObjectPrefix("eu-west", "uploads", id.value().toString());
    }

    private static NewAsset argThatNewAsset(AssetId id, String entryPoint, List<String> objects, long bytes) {
        return org.mockito.ArgumentMatchers.argThat(asset -> asset.id().equals(id)
                && asset.entryPoint().equals(entryPoint)
                && asset.objects().equals(objects)
                && asset.bytes() == bytes);
    }
}