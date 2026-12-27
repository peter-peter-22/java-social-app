package com.example.social.registry;

import com.example.social.contract.media.UploadPurpose;
import com.example.social.contract.media.UploadQuotaExceededException;
import com.example.social.contract.media.UploadReceipt;
import com.example.social.contract.port.UploadQuotaStore;
import com.example.social.contract.user.UserId;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

/** JPA implementation of the durable receipt sliding-window issuance quota. */
@Repository
@RequiredArgsConstructor
@NullMarked
public class JpaUploadQuotaStore implements UploadQuotaStore {
    private final SocialUserCrudRepository users;
    private final UploadReceiptCrudRepository receipts;

    @Override
    @Transactional(readOnly = true)
    public Optional<Instant> retryAtIfExceeded(
            UserId ownerId,
            UploadPurpose purpose,
            Instant windowStart,
            Duration window,
            int maxPerPurpose,
            int maxPerUser
    ) {
        var purposeCount = receipts.countByOwnerAndPurposeSince(ownerId.value(), purpose, windowStart);
        if (purposeCount >= maxPerPurpose)
            return oldest(receipts.oldestByOwnerAndPurposeSince(ownerId.value(), purpose, windowStart), window);
        var userCount = receipts.countByOwnerSince(ownerId.value(), windowStart);
        if (userCount >= maxPerUser)
            return oldest(receipts.oldestByOwnerSince(ownerId.value(), windowStart), window);
        return Optional.empty();
    }

    @Override
    @Transactional
    public UploadReceipt createWithinQuota(
            UploadReceipt receipt,
            Instant now,
            Duration window,
            int maxPerPurpose,
            int maxPerUser
    ) {
        users.lockById(receipt.ownerId().value())
                .orElseThrow(() -> new IllegalArgumentException(
                        "the upload owner does not exist: " + receipt.ownerId().value()));
        var windowStart = now.minus(window);
        var retryAt = retryAtIfExceeded(receipt.ownerId(), receipt.purpose(), windowStart,
                window, maxPerPurpose, maxPerUser);
        if (retryAt.isPresent())
            throw new UploadQuotaExceededException(retryAt.get());
        return receipts.saveAndFlush(UploadReceiptEntity.from(receipt)).toModel();
    }

    private static Optional<Instant> oldest(Instant oldest, Duration window) {
        return oldest == null ? Optional.empty() : Optional.of(oldest.plus(window));
    }
}
