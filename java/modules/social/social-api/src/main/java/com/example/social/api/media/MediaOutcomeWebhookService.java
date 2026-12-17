package com.example.social.api.media;

import com.example.social.contract.media.UploadKey;
import com.example.social.contract.media.UploadReceiptStatus;
import com.example.social.contract.port.UploadReceiptRegistry;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

import java.util.UUID;

/** Applies a verified media upload outcome to the social receipt. */
@Service
@RequiredArgsConstructor
@NullMarked
public class MediaOutcomeWebhookService {
    private static final int MAX_ATTEMPTS = 3;

    private final UploadReceiptRegistry receipts;

    public record Outcome(String uploadKey, String permissionId, String outcome,
                          @Nullable String version, long occurredAt) {
    }

    public void apply(Outcome outcome) {
        boolean success = switch (outcome.outcome()) {
            case "SUCCEEDED" -> true;
            case "FAILED" -> false;
            default -> throw new IllegalArgumentException("unknown media outcome: " + outcome.outcome());
        };
        for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
            var receipt = receipts.findByUploadKey(new UploadKey(outcome.uploadKey()))
                    .orElseThrow(() -> new MediaReceiptNotFoundException(
                            "unknown upload receipt for upload key: " + outcome.uploadKey()));
            if (!receipt.mediaPermissionId().toString().equals(outcome.permissionId()))
                throw new MediaAttachmentRejectedException(
                        "the webhook permission does not match the receipt's upload permission");
            if (apply(receipt.id(), receipt.status(), success))
                return;
        }
        throw new MediaUploadConflictException("the upload receipt could not accept the outcome");
    }

    /** Returns true when the receipt is settled or the transition was applied. */
    private boolean apply(UUID receiptId, UploadReceiptStatus status, boolean success) {
        if (success) {
            return switch (status) {
                case READY, CONFIRMED -> true;
                case FAILED -> throw new MediaUploadConflictException(
                        "the upload receipt already failed: " + receiptId);
                case ISSUED -> receipts.transition(receiptId, UploadReceiptStatus.ISSUED, UploadReceiptStatus.READY);
            };
        }
        return switch (status) {
            case FAILED -> true;
            case CONFIRMED -> throw new MediaUploadConflictException(
                    "the upload receipt is already confirmed: " + receiptId);
            case ISSUED -> receipts.transition(receiptId, UploadReceiptStatus.ISSUED, UploadReceiptStatus.FAILED);
            case READY -> receipts.transition(receiptId, UploadReceiptStatus.READY, UploadReceiptStatus.FAILED);
        };
    }
}
