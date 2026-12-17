package com.example.media.api.upload;

import com.example.media.contract.asset.AssetId;
import com.example.media.contract.port.UploadRegistry;
import com.example.media.contract.upload.Upload;
import com.example.media.contract.upload.UploadId;
import com.example.media.contract.upload.UploadKey;
import com.example.media.contract.upload.UploadPermissionId;
import com.example.media.contract.upload.UploadVisibility;
import com.example.media.contract.worker.UploadJobContext;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class FailMediaUploadTest {
    private static final UploadKey KEY = new UploadKey("cover");
    private static final UploadJobContext JOB = new UploadJobContext(
            AssetId.generate(), KEY, List.of(), null, UploadVisibility.PUBLIC,
            new UploadPermissionId(UUID.randomUUID()), true);

    private final UploadRegistry uploadRegistry = mock();
    private final SocialOutcomeWebhook webhook = mock();
    private final FailMediaUpload useCase = new FailMediaUpload(uploadRegistry, webhook);

    @Test
    void reportsFailureWhenNoUploadExists() {
        when(uploadRegistry.findUpload(KEY)).thenReturn(Optional.empty());

        useCase.fail(JOB);

        verify(webhook).failure(JOB);
    }

    @Test
    void ignoresAJobWhoseUploadAlreadyExists() {
        var upload = new Upload(new UploadId(UUID.randomUUID()), KEY, AssetId.generate(),
                UploadVisibility.PUBLIC, Instant.now());
        when(uploadRegistry.findUpload(KEY)).thenReturn(Optional.of(upload));

        useCase.fail(JOB);

        verifyNoInteractions(webhook);
    }
}
