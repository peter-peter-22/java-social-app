package com.example.media.api.upload;

import com.example.media.contract.asset.AssetDeliveryProtocol;
import com.example.media.contract.asset.AssetId;
import com.example.media.contract.port.UploadRegistry;
import com.example.media.contract.upload.Upload;
import com.example.media.contract.upload.UploadId;
import com.example.media.contract.upload.UploadVisibility;
import com.example.media.contract.worker.OriginalFile;
import com.example.media.contract.worker.UploadJobContext;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class FailMediaUploadTest {
    private static final UploadId UPLOAD_ID = UploadId.generate();
    private static final UploadJobContext JOB = new UploadJobContext(
            UPLOAD_ID, AssetId.generate(),
            new OriginalFile(AssetDeliveryProtocol.IMAGE, "image/jpeg", "jpg", "original.jpg", 3),
            List.of(), null, UploadVisibility.PUBLIC, true);

    private final UploadRegistry uploadRegistry = mock();
    private final SocialOutcomeWebhook webhook = mock();
    private final FailMediaUpload useCase = new FailMediaUpload(
            uploadRegistry, webhook, new MediaUploadMetrics(new SimpleMeterRegistry()));

    @Test
    void reportsFailureWhenNoUploadExists() {
        when(uploadRegistry.findUpload(UPLOAD_ID)).thenReturn(Optional.empty());

        useCase.fail(JOB);

        verify(webhook).failure(JOB);
    }

    @Test
    void ignoresAJobWhoseUploadAlreadyExists() {
        var upload = new Upload(UPLOAD_ID, "eu-west", AssetId.generate(),
                UploadVisibility.PUBLIC, Instant.now());
        when(uploadRegistry.findUpload(UPLOAD_ID)).thenReturn(Optional.of(upload));

        useCase.fail(JOB);

        verifyNoInteractions(webhook);
    }
}
