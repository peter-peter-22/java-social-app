package com.example.social.api.media;

import com.example.media.client.MediaAdminClient;
import com.example.media.contract.format.SupportedFileType;
import com.example.media.contract.upload.UploadVisibility;
import com.example.social.contract.media.UploadKey;
import com.example.social.contract.media.UploadPurpose;
import com.example.social.contract.media.UploadReceipt;
import com.example.social.contract.media.UploadReceiptStatus;
import com.example.social.contract.port.UploadReceiptRegistry;
import com.example.social.contract.user.UserId;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClientException;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

/** Issues one media upload permission for a social purpose and records the social receipt. */
@Service
@RequiredArgsConstructor
@NullMarked
public class RequestUploadPermission {
    private static final long PERMISSION_TTL_SECONDS = 900;

    private final MediaAdminClient media;
    private final MediaTransformationProvisioner transformations;
    private final UploadReceiptRegistry receipts;
    private final Clock clock;

    public record Request(UploadPurpose purpose, String extension, String contentType) {
    }

    public record Issued(
            UUID receiptId,
            String uploadKey,
            String permission,
            Instant expiresAt,
            UploadPolicy policy,
            String extension,
            String contentType
    ) {
    }

    public Issued issue(UserId ownerId, Request request) {
        var policy = UploadPolicies.forPurpose(request.purpose());
        var extension = SupportedFileType.normalizeExtension(request.extension());
        var allowed = policy.requireFile(extension, request.contentType());
        transformations.ensureAvailable();

        MediaAdminClient.IssuedUploadPermission issued;
        try {
            issued = media.createUploadPermission(new MediaAdminClient.NewUploadPermission(
                    null,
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

        var receipt = receipts.create(new UploadReceipt(
                UUID.randomUUID(),
                ownerId,
                request.purpose(),
                UUID.fromString(issued.permissionId()),
                new UploadKey(issued.uploadKey()),
                allowed.contentType(),
                extension,
                UploadReceiptStatus.ISSUED,
                issued.expiresAt(),
                clock.instant(),
                null));
        return new Issued(
                receipt.id(),
                issued.uploadKey(),
                issued.permission(),
                issued.expiresAt(),
                policy,
                extension,
                allowed.contentType());
    }
}
