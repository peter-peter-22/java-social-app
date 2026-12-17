package com.example.media.contract.upload;

import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * A verified upload permission: the signed claims of one upload token.
 *
 * <p>The claims are authoritative for the upload that consumes the permission. The permission id
 * identifies the issued credential; it is used as the regional usage-counter key and as the
 * provenance value recorded on receipts, manifests, and outcome webhooks. The use budget is
 * enforced outside this model by the regional memory store.</p>
 */
public record UploadPermission(
        UploadPermissionId id,
        UploadKey uploadKey,
        String extension,
        @Nullable String contentType,
        @Nullable Long maxBytes,
        List<String> eagerTransformationNames,
        @Nullable String incomingTransformationName,
        UploadVisibility visibility,
        Instant expiresAt,
        int maxUses,
        boolean webhookEnabled
) {
    public UploadPermission {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(uploadKey, "uploadKey");
        Objects.requireNonNull(extension, "extension");
        if (extension.isBlank())
            throw new IllegalArgumentException("the extension must not be blank");
        if (maxBytes != null && maxBytes <= 0)
            throw new IllegalArgumentException("maxBytes must be positive: " + maxBytes);
        Objects.requireNonNull(eagerTransformationNames, "eagerTransformationNames");
        eagerTransformationNames = List.copyOf(eagerTransformationNames);
        Objects.requireNonNull(visibility, "visibility");
        Objects.requireNonNull(expiresAt, "expiresAt");
        if (maxUses <= 0)
            throw new IllegalArgumentException("maxUses must be positive: " + maxUses);
    }

    /** Whether the permission's signature is still within its valid time at the given instant. */
    public boolean isUnexpiredAt(Instant now) {
        Objects.requireNonNull(now, "now");
        return expiresAt.isAfter(now);
    }
}
