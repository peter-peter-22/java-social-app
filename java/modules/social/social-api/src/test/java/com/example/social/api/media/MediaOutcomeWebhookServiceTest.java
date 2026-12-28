package com.example.social.api.media;

import com.example.social.contract.media.UploadPurpose;
import com.example.social.contract.media.UploadReceipt;
import com.example.social.contract.media.UploadReceiptStatus;
import com.example.social.contract.port.UploadReceiptRegistry;
import com.example.social.contract.user.UserId;
import io.micrometer.observation.ObservationRegistry;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MediaOutcomeWebhookServiceTest {
    private static final UUID RECEIPT_ID = UUID.randomUUID();
    private static final UUID UPLOAD_ID = UUID.randomUUID();

    private final UploadReceiptRegistry receipts = mock();
    private final MediaOutcomeWebhookService service =
            new MediaOutcomeWebhookService(receipts, ObservationRegistry.NOOP);

    @Test
    void successMarksAnIssuedReceiptReady() {
        when(receipts.findByUploadId(UPLOAD_ID)).thenReturn(Optional.of(receipt(UploadReceiptStatus.ISSUED)));
        when(receipts.transition(RECEIPT_ID, UploadReceiptStatus.ISSUED, UploadReceiptStatus.READY)).thenReturn(true);

        service.apply(outcome("SUCCEEDED"));

        verify(receipts).transition(RECEIPT_ID, UploadReceiptStatus.ISSUED, UploadReceiptStatus.READY);
    }

    @Test
    void repeatedSuccessIsIdempotent() {
        when(receipts.findByUploadId(UPLOAD_ID)).thenReturn(Optional.of(receipt(UploadReceiptStatus.READY)));

        service.apply(outcome("SUCCEEDED"));

        verify(receipts, never()).transition(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any());
    }

    @Test
    void failureMovesIssuedAndReadyReceiptsToFailed() {
        when(receipts.findByUploadId(UPLOAD_ID)).thenReturn(Optional.of(receipt(UploadReceiptStatus.READY)));
        when(receipts.transition(RECEIPT_ID, UploadReceiptStatus.READY, UploadReceiptStatus.FAILED)).thenReturn(true);

        service.apply(outcome("FAILED"));

        verify(receipts).transition(RECEIPT_ID, UploadReceiptStatus.READY, UploadReceiptStatus.FAILED);
    }

    @Test
    void rejectsAnUnknownUploadId() {
        when(receipts.findByUploadId(UPLOAD_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.apply(outcome("SUCCEEDED")))
                .isInstanceOf(MediaReceiptNotFoundException.class);
        verify(receipts, never()).transition(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any());
    }

    @Test
    void lateSuccessAfterExpiryIsIgnored() {
        when(receipts.findByUploadId(UPLOAD_ID)).thenReturn(Optional.of(receipt(UploadReceiptStatus.EXPIRED)));

        service.apply(outcome("SUCCEEDED"));

        verify(receipts, never()).transition(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any());
    }

    @Test
    void rejectsSuccessAfterFailure() {
        when(receipts.findByUploadId(UPLOAD_ID)).thenReturn(Optional.of(receipt(UploadReceiptStatus.FAILED)));

        assertThatThrownBy(() -> service.apply(outcome("SUCCEEDED")))
                .isInstanceOf(MediaUploadConflictException.class);
    }

    private static MediaOutcomeWebhookService.Outcome outcome(String value) {
        return new MediaOutcomeWebhookService.Outcome(UPLOAD_ID, value, null, 1L);
    }

    private static UploadReceipt receipt(UploadReceiptStatus status) {
        return new UploadReceipt(
                RECEIPT_ID, new UserId(UUID.randomUUID()), UploadPurpose.POST_IMAGE, UPLOAD_ID,
                "image/jpeg", "jpg", status, Instant.now().plusSeconds(600), Instant.now(), null);
    }
}
