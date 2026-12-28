package com.example.media.api.upload;

import com.example.media.api.security.UploadPermissionValidator;
import com.example.media.contract.asset.*;
import com.example.media.contract.object.ObjectRef;
import com.example.media.contract.port.*;
import com.example.media.contract.upload.*;
import com.example.media.contract.worker.UploadJobContext;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.observation.ObservationRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.util.unit.DataSize;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class StartRawUploadTest {
    private static final UploadIntakeProperties INTAKE = new UploadIntakeProperties(
            DataSize.ofMegabytes(250), DataSize.ofMegabytes(260), DataSize.ofMegabytes(1));
    private final ObjectStore objects = mock();
    private final UploadPermissionValidator permissions = mock();
    private final CompleteMediaUpload completion = mock();
    private final FailMediaUpload failures = mock();
    private final StartRawUpload useCase = new StartRawUpload(
            new UploadPreparation(objects, permissions, INTAKE), completion, failures,
            new MediaUploadMetrics(new SimpleMeterRegistry()), ObservationRegistry.NOOP);
    private static final UploadId UPLOAD_ID = UploadId.generate();
    private static final AssetPlacement STAGING = new AssetPlacement("eu-west", "staging");

    @ParameterizedTest
    @CsvSource({"zip, application/zip", "pdf, application/pdf", "txt, text/plain", "opaque, application/x-custom"})
    void storesTheMultipartContentTypeWithoutInferringTheFormat(String extension, String contentType) {
        var upload = stubUpload();
        var content = new ByteArrayInputStream(new byte[]{1, 2, 3});

        var result = useCase.start(request(extension, contentType, 3L), content, 3, contentType);

        assertThat(result.upload()).isSameAs(upload);
        assertThat(result.async()).isFalse();
        var job = ArgumentCaptor.forClass(UploadJobContext.class);
        verify(completion).completeOriginal(job.capture());
        var prepared = job.getValue();
        // A permission-less upload generates its upload id at upload start.
        assertThat(prepared.uploadId()).isNotNull();
        assertThat(prepared.uploadId().value()).isEqualTo(result.uploadId().value());
        assertThat(prepared.originalFile().deliveryProtocol()).isEqualTo(AssetDeliveryProtocol.RAW);
        assertThat(prepared.originalFile().contentType()).isEqualTo(contentType);
        assertThat(prepared.originalFile().extension()).isEqualTo(extension);
        assertThat(prepared.originalFile().entryPoint()).isEqualTo("original." + extension);
        assertThat(prepared.originalFile().bytes()).isEqualTo(3);
        // The original is written to the staging placement; no asset row is registered before finalize.
        var expectedSource = STAGING.prefixOf(prepared.originalAssetId())
                .resolve("original." + extension);
        assertThat(expectedSource.bucket()).isEqualTo("staging");
        var ref = ArgumentCaptor.forClass(ObjectRef.class);
        verify(objects).put(ref.capture(), eq(content), eq(3L), eq(contentType));
        assertThat(ref.getValue()).isEqualTo(expectedSource);
        assertThat(content.readAllBytes()).containsExactly(1, 2, 3);
    }

    @Test
    void rejectsTransformationsAndAsyncBeforeWriting() {
        var requests = List.of(
                new StartMediaUpload.Request(null, "txt", null, null, List.of("profile"), null, null),
                new StartMediaUpload.Request(null, "txt", null, null, null, "optimize", null),
                new StartMediaUpload.Request(null, "txt", null, null, null, null, true));
        for (var request : requests)
            assertThatThrownBy(() -> useCase.start(request, new ByteArrayInputStream(new byte[3]), 3, "text/plain"))
                    .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(objects, permissions, completion, failures);
    }

    @Test
    void permissionSuppliesTheUploadIdVisibilityAndWebhook() {
        stubUpload();
        var permission = new UploadPermission(UPLOAD_ID, "txt", "text/plain", 3L,
                List.of(), null, UploadVisibility.PRIVATE, Instant.now().plusSeconds(60), 1, true);
        when(permissions.consume(eq("up3_token"), any())).thenReturn(permission);

        useCase.start(new StartMediaUpload.Request("up3_token", "txt", null, null, null, null, false),
                new ByteArrayInputStream(new byte[3]), 3, "text/plain");

        var job = ArgumentCaptor.forClass(UploadJobContext.class);
        verify(completion).completeOriginal(job.capture());
        assertThat(job.getValue().uploadId()).isEqualTo(UPLOAD_ID);
        assertThat(job.getValue().visibility()).isEqualTo(UploadVisibility.PRIVATE);
        assertThat(job.getValue().webhookEnabled()).isTrue();
    }

    @Test
    void deniedPermissionDoesNotStoreOrCompleteTheUpload() {
        when(permissions.consume(any(), any())).thenThrow(new UploadPermissionDeniedException("denied"));
        assertThatThrownBy(() -> useCase.start(request("txt", null, null),
                new ByteArrayInputStream(new byte[3]), 3, "text/plain"))
                .isInstanceOf(UploadPermissionDeniedException.class);
        verifyNoInteractions(completion, failures);
        verifyNoInteractions(objects);
    }

    @Test
    void storageFailureNeverCompletesTheUpload() {
        stubUpload();
        doThrow(new IllegalStateException("storage down")).when(objects)
                .put(any(), any(InputStream.class), anyLong(), any());
        assertThatThrownBy(() -> useCase.start(request("txt", null, null),
                new ByteArrayInputStream(new byte[3]), 3, "text/plain"))
                .isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(completion, failures);
    }

    private Upload stubUpload() {
        when(objects.stagingPlacement()).thenReturn(STAGING);
        var upload = new Upload(UPLOAD_ID, "eu-west", AssetId.generate(),
                UploadVisibility.PUBLIC, Instant.now());
        when(completion.completeOriginal(any())).thenReturn(upload);
        return upload;
    }

    private static StartMediaUpload.Request request(String extension, String contentType, Long bytes) {
        return new StartMediaUpload.Request(null, extension, contentType, bytes, null, null, null);
    }
}
