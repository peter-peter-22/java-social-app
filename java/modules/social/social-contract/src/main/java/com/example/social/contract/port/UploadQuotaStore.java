package com.example.social.contract.port;

import com.example.social.contract.media.UploadPurpose;
import com.example.social.contract.media.UploadQuotaExceededException;
import com.example.social.contract.media.UploadReceipt;
import com.example.social.contract.user.UserId;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

/**
 * The issuance quota of upload receipts. The sliding window is over the durable receipt rows, so
 * it survives restarts and matches exactly what the user was issued.
 */
public interface UploadQuotaStore {

    /**
     * Preflight check before calling the media service. Returns the earliest retry instant when
     * either the per-purpose or per-user cap is already exhausted.
     */
    Optional<Instant> retryAtIfExceeded(
            UserId ownerId,
            UploadPurpose purpose,
            Instant windowStart,
            Duration window,
            int maxPerPurpose,
            int maxPerUser);

    /**
     * Atomically locks the owner and inserts the receipt only when both caps still fit. Throws
     * {@link UploadQuotaExceededException} without inserting when a concurrent request won the
     * last slot.
     */
    UploadReceipt createWithinQuota(
            UploadReceipt receipt,
            Instant now,
            Duration window,
            int maxPerPurpose,
            int maxPerUser);
}
