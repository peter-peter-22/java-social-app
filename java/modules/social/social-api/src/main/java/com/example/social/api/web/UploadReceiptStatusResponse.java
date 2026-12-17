package com.example.social.api.web;

import com.example.social.contract.media.UploadReceiptStatus;

import java.time.Instant;
import java.util.UUID;

/** The client-visible status of one social upload receipt. */
public record UploadReceiptStatusResponse(
        UUID receiptId,
        String uploadKey,
        UploadReceiptStatus status,
        Instant expiresAt
) {
}
