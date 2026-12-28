package com.example.social.api.media;

import com.example.observability.MdcContext;
import com.example.social.contract.media.UploadReceiptStatus;
import com.example.social.contract.port.UploadReceiptRegistry;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** Applies a verified media upload outcome to the social receipt. */
@Slf4j
@Service
@RequiredArgsConstructor
@NullMarked
public class MediaOutcomeWebhookService {
    private static final int MAX_ATTEMPTS = 3;

    private final UploadReceiptRegistry receipts;
    private final ObservationRegistry observations;

    public record Outcome(UUID uploadId, String outcome, @Nullable String version, long occurredAt) {
    }

    public void apply(Outcome outcome) {
        var observation = Observation.createNotStarted("social.media.webhook.apply", observations)
                .lowCardinalityKeyValue("outcome", outcome.outcome().toLowerCase(Locale.ROOT))
                .highCardinalityKeyValue("upload.id", outcome.uploadId().toString());
        observation.observe(() -> {
            try (var ignored = MdcContext.with("upload.id", outcome.uploadId().toString())) {
                applyInternal(outcome);
                log.info("Media upload outcome applied uploadId={} outcome={}",
                        outcome.uploadId(), outcome.outcome());
            }
        });
    }

    private void applyInternal(Outcome outcome) {
        boolean success = switch (outcome.outcome()) {
            case "SUCCEEDED" -> true;
            case "FAILED" -> false;
            default -> throw new IllegalArgumentException("unknown media outcome: " + outcome.outcome());
        };
        for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
            var receipt = receipts.findByUploadId(outcome.uploadId())
                    .orElseThrow(() -> new MediaReceiptNotFoundException(
                            "unknown upload receipt for upload id: " + outcome.uploadId()));
            if (apply(receipt.id(), receipt.status(), success))
                return;
        }
        throw new MediaUploadConflictException("the upload receipt could not accept the outcome");
    }

    /** Returns true when the receipt is settled or the transition was applied. */
    private boolean apply(UUID receiptId, UploadReceiptStatus status, boolean success) {
        if (success) {
            return switch (status) {
                case READY, CONFIRMED, EXPIRED -> true;
                case FAILED -> throw new MediaUploadConflictException(
                        "the upload receipt already failed: " + receiptId);
                case ISSUED -> receipts.transition(receiptId, UploadReceiptStatus.ISSUED, UploadReceiptStatus.READY);
            };
        }
        return switch (status) {
            case FAILED, EXPIRED -> true;
            case CONFIRMED -> throw new MediaUploadConflictException(
                    "the upload receipt is already confirmed: " + receiptId);
            case ISSUED -> receipts.transition(receiptId, UploadReceiptStatus.ISSUED, UploadReceiptStatus.FAILED);
            case READY -> receipts.transition(receiptId, UploadReceiptStatus.READY, UploadReceiptStatus.FAILED);
        };
    }
}
