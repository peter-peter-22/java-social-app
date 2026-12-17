package com.example.media.api.upload;

import com.example.media.api.security.UploadPermissionValidator;
import com.example.media.contract.asset.*;
import com.example.media.contract.object.ObjectLifetime;
import com.example.media.contract.port.*;
import com.example.media.contract.upload.*;
import com.example.media.contract.worker.UploadJobContext;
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
    private final AssetStore assets = mock();
    private final ObjectStore objects = mock();
    private final UploadPermissionValidator permissions = mock();
    private final CompleteMediaUpload completion = mock();
    private final FailMediaUpload failures = mock();
    private final StartRawUpload useCase = new StartRawUpload(
            new UploadPreparation(assets, objects, permissions,
                    new TransactionTemplate(mock(PlatformTransactionManager.class))), completion, failures);
    private static final UploadKey KEY = new UploadKey("document");
    private static final AssetPlacement PLACEMENT = new AssetPlacement("eu-west", "uploads");

    @ParameterizedTest
    @CsvSource({"zip, application/zip", "pdf, application/pdf", "txt, text/plain", "opaque, application/x-custom"})
    void storesTheMultipartContentTypeWithoutInferringTheFormat(String extension, String contentType) {
        var upload = stubUpload();
        var content = new ByteArrayInputStream(new byte[]{1, 2, 3});

        var result = useCase.start(request(extension, contentType, 3L), content, 3, contentType);

        assertThat(result.upload()).isSameAs(upload);
        assertThat(result.async()).isFalse();
        var asset = ArgumentCaptor.forClass(NewAsset.class);
        verify(assets).registerAsset(asset.capture());
        var stored = asset.getValue();
        assertThat(stored.deliveryProtocol()).isEqualTo(AssetDeliveryProtocol.RAW);
        assertThat(stored.contentType()).isEqualTo(contentType);
        assertThat(stored.objects()).containsExactly("original." + extension);
        verify(objects).put(stored.placement().prefixOf(stored.id()).resolve(stored.entryPoint()),
                content, 3, contentType, ObjectLifetime.TEMPORARY);
        var job = ArgumentCaptor.forClass(UploadJobContext.class);
        verify(completion).completeOriginal(job.capture());
        assertThat(job.getValue().uploadKey()).isEqualTo(KEY);
        assertThat(job.getValue().originalAssetId()).isEqualTo(stored.id());
        assertThat(content.readAllBytes()).containsExactly(1, 2, 3);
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
        verifyNoInteractions(assets, objects, permissions, completion, failures);
    }

    @Test
    void permissionSuppliesTheKeyVisibilityAndIdentity() {
        stubUpload();
        var permissionId = new UploadPermissionId(UUID.randomUUID());
        var permission = new UploadPermission(permissionId, KEY, "txt", "text/plain", 3L,
                List.of(), null, UploadVisibility.PRIVATE, Instant.now().plusSeconds(60), 1, true);
        when(permissions.consume(eq("up2_token"), any())).thenReturn(permission);

        useCase.start(new StartMediaUpload.Request("up2_token", null, "txt", null, null, null, null, false),
                new ByteArrayInputStream(new byte[3]), 3, "text/plain");

        var job = ArgumentCaptor.forClass(UploadJobContext.class);
        verify(completion).completeOriginal(job.capture());
        assertThat(job.getValue().uploadKey()).isEqualTo(KEY);
        assertThat(job.getValue().visibility()).isEqualTo(UploadVisibility.PRIVATE);
        assertThat(job.getValue().uploadPermissionId()).isEqualTo(permissionId);
        assertThat(job.getValue().webhookEnabled()).isTrue();
    }

    @Test
    void deniedPermissionDoesNotStoreOrCompleteTheUpload() {
        when(permissions.consume(any(), any())).thenThrow(new UploadPermissionDeniedException("denied"));
        assertThatThrownBy(() -> useCase.start(request("txt", null, null),
                new ByteArrayInputStream(new byte[3]), 3, "text/plain"))
                .isInstanceOf(UploadPermissionDeniedException.class);
        verifyNoInteractions(assets, completion, failures);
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
        var upload = new Upload(new UploadId(UUID.randomUUID()), KEY, AssetId.generate(),
                UploadVisibility.PUBLIC, Instant.now());
        when(completion.completeOriginal(any())).thenReturn(upload);
        return upload;
    }

    private static StartMediaUpload.Request request(String extension, String contentType, Long bytes) {
        return new StartMediaUpload.Request(null, KEY.value(), extension, contentType, bytes, null, null, null);
    }
}
