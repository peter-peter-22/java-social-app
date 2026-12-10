package com.example.social.contract.media;

import com.example.social.contract.user.UserId;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * The social receipt of one issued media upload permission. It binds the upload key and media
 * permission to the owner and purpose, and records the one-way confirmation to an attachment.
 * The raw media permission token is never part of this record.
 */
public record UploadReceipt(
        UUID id,
        UserId ownerId,
        UploadPurpose purpose,
        UUID mediaPermissionId,
        UploadKey uploadKey,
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
        Objects.requireNonNull(mediaPermissionId, "mediaPermissionId");
        Objects.requireNonNull(uploadKey, "uploadKey");
        Objects.requireNonNull(sourceContentType, "sourceContentType");
        Objects.requireNonNull(sourceExtension, "sourceExtension");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(expiresAt, "expiresAt");
        Objects.requireNonNull(createdAt, "createdAt");
        if ((status == UploadReceiptStatus.CONFIRMED) != (confirmedAt != null))
            throw new IllegalArgumentException("only a confirmed receipt has a confirmation instant");
    }
}
