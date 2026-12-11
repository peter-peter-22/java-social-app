package com.example.media.api.upload;

import com.example.media.api.security.UploadPermissionValidator;
import com.example.media.contract.asset.*;
import com.example.media.contract.object.ObjectLifetime;
import com.example.media.contract.port.*;
import com.example.media.contract.upload.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class StartRawUploadTest {
    private final UploadRegistry registry = mock();
    private final AssetStore assets = mock();
    private final ObjectStore objects = mock();
    private final UploadPermissionValidator permissions = mock();
    private final CompleteMediaUpload completion = mock();
    private final StartRawUpload useCase = new StartRawUpload(
            new UploadPreparation(registry, assets, objects, permissions,
                    new TransactionTemplate(mock(PlatformTransactionManager.class))), completion);
    private static final UploadKey KEY = new UploadKey("document");
    private static final AttemptId ATTEMPT = new AttemptId(UUID.randomUUID());
    private static final AssetPlacement PLACEMENT = new AssetPlacement("eu-west", "uploads");

    @ParameterizedTest
    @CsvSource({
            "zip, application/zip",
            "pdf, application/pdf",
            "txt, text/plain",
            "opaque, application/x-custom",
            "tiff, image/tiff"})
    void storesTheMultipartContentTypeWithoutInferringTheFormat(String extension, String contentType) {
        var upload = stubUpload();
        var content = new ByteArrayInputStream(new byte[]{1, 2, 3});

        var result = useCase.start(request(extension, contentType, 3L), content, 3, contentType);

        assertThat(result.upload()).isSameAs(upload);
        assertThat(result.async()).isFalse();
        var asset = ArgumentCaptor.forClass(NewAsset.class);
        var order = inOrder(assets, objects, registry, completion);
        order.verify(assets).registerAsset(asset.capture());
        var stored = asset.getValue();
        assertThat(stored.deliveryProtocol()).isEqualTo(AssetDeliveryProtocol.RAW);
        assertThat(stored.contentType()).isEqualTo(contentType);
        assertThat(stored.bytes()).isEqualTo(3);
        assertThat(stored.directory()).isFalse();
        assertThat(stored.objects()).containsExactly("original." + extension);
        order.verify(objects).put(stored.placement().prefixOf(stored.id()).resolve(stored.entryPoint()),
                content, 3, contentType, ObjectLifetime.TEMPORARY);
        order.verify(completion).completeOriginal(ATTEMPT);
        assertThat(content.readAllBytes()).containsExactly(1, 2, 3);
        verify(assets, never()).setImageMetadata(any(), any());
        verify(assets, never()).setVideoMetadata(any(), any());
        verifyNoMoreInteractions(completion);
        verify(registry).createAttempt(new NewUploadAttempt(
                KEY, stored.id(), List.of(), null, UploadVisibility.PUBLIC, null));
    }

    @Test
    void missingContentTypeUsesTheExistingOctetStreamFallback() {
        stubUpload();
        useCase.start(request("txt", "application/octet-stream", 3L),
                new ByteArrayInputStream(new byte[3]), 3, null);
        verify(objects).put(any(), any(), eq(3L), eq("application/octet-stream"), eq(ObjectLifetime.TEMPORARY));
        verify(assets).registerAsset(argThat(asset -> asset.contentType().equals("application/octet-stream")));
    }

    @ParameterizedTest
    @CsvSource({"text/plain, 4, 3", "application/pdf, 3, 3", "text/plain, 0, 0"})
    void rejectsSizeContentTypeAndEmptyFileMismatchesBeforeWriting(String desiredType, long desiredBytes, long bytes) {
        assertThatThrownBy(() -> useCase.start(request("txt", desiredType, desiredBytes),
                new ByteArrayInputStream(new byte[3]), bytes, "text/plain"))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(registry, assets, objects, permissions, completion);
    }

    @Test
    void rejectsTransformationsAndAsyncBeforeWriting() {
        var requests = List.of(
                new StartMediaUpload.Request(null, "document", "txt", null, null, List.of("profile"), null, null),
                new StartMediaUpload.Request(null, "document", "txt", null, null, null, "optimize", null),
                new StartMediaUpload.Request(null, "document", "txt", null, null, null, null, true));
        for (var request : requests)
            assertThatThrownBy(() -> useCase.start(request, new ByteArrayInputStream(new byte[3]), 3, "text/plain"))
                    .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(registry, assets, objects, permissions, completion);
    }

    @Test
    void permissionSuppliesTheKeyAndVisibilityAndReceivesRawConstraints() {
        stubUpload();
        var permissionId = new UploadPermissionId(UUID.randomUUID());
        var permission = new UploadPermission(permissionId, "hash", KEY, "txt", "text/plain", 3L,
                List.of(), null, UploadVisibility.PRIVATE, Instant.now().plusSeconds(60), 1, 1,
                UploadPermissionStatus.ACTIVE, Instant.now());
        when(permissions.consume(eq("up1_token"), any())).thenReturn(permission);

        useCase.start(new StartMediaUpload.Request("up1_token", null, "txt", null, null, null, null, false),
                new ByteArrayInputStream(new byte[3]), 3, "text/plain");

        verify(permissions).consume("up1_token",
                new UploadPermissionValidator.Constraints(null, "txt", "text/plain", 3, List.of(), null));
        verify(registry).createAttempt(argThat(attempt -> attempt.key().equals(KEY)
                && attempt.visibility() == UploadVisibility.PRIVATE && permissionId.equals(attempt.uploadPermissionId())));
    }

    @Test
    void deniedPermissionDoesNotStoreOrCompleteTheUpload() {
        when(objects.homePlacement()).thenReturn(PLACEMENT);
        when(permissions.consume(any(), any())).thenThrow(new UploadPermissionDeniedException("denied"));
        assertThatThrownBy(() -> useCase.start(request("txt", null, null),
                new ByteArrayInputStream(new byte[3]), 3, "text/plain"))
                .isInstanceOf(UploadPermissionDeniedException.class);
        verifyNoInteractions(registry, assets, completion);
        verify(objects, never()).put(any(), any(), anyLong(), any(), any());
    }

    @Test
    void storageFailureNeverCompletesTheUpload() {
        stubUpload();
        doThrow(new IllegalStateException("storage down")).when(objects)
                .put(any(), any(InputStream.class), anyLong(), any(), any());
        assertThatThrownBy(() -> useCase.start(request("txt", null, null),
                new ByteArrayInputStream(new byte[3]), 3, "text/plain"))
                .isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(completion);
    }

    private Upload stubUpload() {
        when(objects.homePlacement()).thenReturn(PLACEMENT);
        when(registry.createAttempt(any())).thenReturn(ATTEMPT);
        var upload = new Upload(new UploadId(UUID.randomUUID()), KEY, AssetId.generate(),
                UploadVisibility.PUBLIC, Instant.now());
        when(completion.completeOriginal(ATTEMPT)).thenReturn(upload);
        return upload;
    }

    private static StartMediaUpload.Request request(String extension, String contentType, Long bytes) {
        return new StartMediaUpload.Request(null, KEY.value(), extension, contentType, bytes, null, null, null);
    }
}