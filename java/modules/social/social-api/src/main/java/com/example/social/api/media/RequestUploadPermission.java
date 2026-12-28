package com.example.social.api.media;

import com.example.media.client.MediaAdminClient;
import com.example.media.contract.format.SupportedFileType;
import com.example.media.contract.upload.UploadId;
import com.example.media.contract.upload.UploadVisibility;
import com.example.observability.MdcContext;
import com.example.social.contract.media.UploadPurpose;
import com.example.social.contract.media.UploadQuotaExceededException;
import com.example.social.contract.media.UploadReceipt;
import com.example.social.contract.media.UploadReceiptStatus;
import com.example.social.contract.port.UploadQuotaStore;
import com.example.social.contract.port.UploadReceiptRegistry;
import com.example.social.contract.user.UserId;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NullMarked;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClientException;

import java.time.Clock;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** Issues one media upload permission for a social purpose and records the social receipt. */
@Slf4j
@Service
@RequiredArgsConstructor
@NullMarked
public class RequestUploadPermission {
    private static final long PERMISSION_TTL_SECONDS = 900;

    private final MediaAdminClient media;
    private final MediaTransformationProvisioner transformations;
    private final UploadReceiptRegistry receipts;
    private final UploadQuotaStore quotaStore;
    private final UploadQuotaProperties quotaProperties;
    private final Clock clock;
    private final SocialUploadMetrics metrics;
    private final ObservationRegistry observations;

    public record Request(UploadPurpose purpose, String extension, String contentType) {
    }

    public record Issued(
            UUID receiptId,
            UploadId uploadId,
            String permission,
            Instant expiresAt,
            UploadPolicy policy,
            String extension,
            String contentType
    ) {
    }

    public Issued issue(UserId ownerId, Request request) {
        var purpose = request.purpose();
        var purposeTag = purpose.name().toLowerCase(Locale.ROOT);
        var observation = Observation.createNotStarted("social.upload.permission.issue", observations)
                .lowCardinalityKeyValue("purpose", purposeTag)
                .highCardinalityKeyValue("user.id", ownerId.value().toString());
        return observation.observe(() -> {
            try (var ignored = MdcContext.with(Map.of(
                    "user.id", ownerId.value().toString(),
                    "upload.purpose", purposeTag))) {
                try {
                    var issued = issueInternal(ownerId, request);
                    metrics.permissionIssued(purpose);
                    try (var ignoredReceipt = MdcContext.with(Map.of(
                            "upload.id", issued.uploadId().value().toString(),
                            "receipt.id", issued.receiptId().toString()))) {
                        log.info("Upload permission issued uploadId={} receiptId={} purpose={}",
                                issued.uploadId().value(), issued.receiptId(), purposeTag);
                    }
                    return issued;
                } catch (RuntimeException e) {
                    var reason = reason(e);
                    metrics.permissionRejected(purpose, reason);
                    log.info("Upload permission rejected purpose={} reason={}", purposeTag, reason);
                    throw e;
                }
            }
        });
    }

    private Issued issueInternal(UserId ownerId, Request request) {
        var policy = UploadPolicies.forPurpose(request.purpose());
        var extension = SupportedFileType.normalizeExtension(request.extension());
        var allowed = policy.requireFile(extension, request.contentType());
        var beforeMedia = clock.instant();
        if (quotaProperties.enabled()) {
            var retryAt = quotaStore.retryAtIfExceeded(
                    ownerId, request.purpose(), beforeMedia.minus(quotaProperties.window()),
                    quotaProperties.window(), quotaProperties.maxPerPurpose(), quotaProperties.maxPerUser());
            if (retryAt.isPresent())
                throw new UploadQuotaExceededException(retryAt.get());
        }
        transformations.ensureAvailable();

        MediaAdminClient.IssuedUploadPermission issued;
        try {
            issued = media.createUploadPermission(new MediaAdminClient.NewUploadPermission(
                    extension,
                    allowed.contentType(),
                    policy.maxBytes(),
                    policy.eagerTransformations(),
                    policy.incomingTransformation(),
                    UploadVisibility.PUBLIC,
                    PERMISSION_TTL_SECONDS,
                    1,
                    true));
        } catch (RestClientException e) {
            throw new MediaServiceUnavailableException("could not issue a media upload permission", e);
        }
        if (issued == null)
            throw new MediaServiceUnavailableException("the media service returned no upload permission", null);

        var receipt = quotaProperties.enabled()
                ? quotaStore.createWithinQuota(
                        new UploadReceipt(
                                UUID.randomUUID(), ownerId, request.purpose(), issued.uploadId().value(),
                                allowed.contentType(), extension, UploadReceiptStatus.ISSUED,
                                issued.expiresAt(), clock.instant(), null),
                        clock.instant(), quotaProperties.window(),
                        quotaProperties.maxPerPurpose(), quotaProperties.maxPerUser())
                : receipts.create(new UploadReceipt(
                        UUID.randomUUID(), ownerId, request.purpose(), issued.uploadId().value(),
                        allowed.contentType(), extension, UploadReceiptStatus.ISSUED,
                        issued.expiresAt(), clock.instant(), null));
        return new Issued(
                receipt.id(),
                issued.uploadId(),
                issued.permission(),
                issued.expiresAt(),
                policy,
                extension,
                allowed.contentType());
    }

    /** The bounded rejection vocabulary of the issuance counter and log line. */
    private static String reason(RuntimeException exception) {
        return switch (exception) {
            case UploadQuotaExceededException ignored -> "quota";
            case IllegalArgumentException ignored -> "invalid";
            case MediaServiceUnavailableException ignored -> "media_unavailable";
            default -> "other";
        };
    }
}
