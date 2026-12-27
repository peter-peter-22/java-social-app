package com.example.social.contract.media;

import com.example.social.contract.user.UserId;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * The social receipt of one issued media upload permission. It binds the upload id to the owner
 * and purpose, and records the one-way confirmation to an attachment. The upload id is the one
 * identity of the media upload (the permission's claim and the upload row's primary key). The raw
 * media permission token is never part of this record.
 */
public record UploadReceipt(
        UUID id,
        UserId ownerId,
        UploadPurpose purpose,
        UUID uploadId,
        String sourceContentType,
        String sourceExtension,
        UploadReceiptStatus status,
        Instant expiresAt,
        Instant createdAt,
        @Nullable Instant confirmedAt
) {
    public UploadReceipt {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(ownerId, "ownerId");
        Objects.requireNonNull(purpose, "purpose");
        Objects.requireNonNull(uploadId, "uploadId");
        Objects.requireNonNull(sourceContentType, "sourceContentType");
        Objects.requireNonNull(sourceExtension, "sourceExtension");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(expiresAt, "expiresAt");
        Objects.requireNonNull(createdAt, "createdAt");
        if ((status == UploadReceiptStatus.CONFIRMED) != (confirmedAt != null))
            throw new IllegalArgumentException("only a confirmed receipt has a confirmation instant");
    }
}
