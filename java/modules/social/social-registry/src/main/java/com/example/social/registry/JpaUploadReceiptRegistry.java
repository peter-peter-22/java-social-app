package com.example.social.registry;

import com.example.social.contract.media.UploadKey;
import com.example.social.contract.media.UploadReceipt;
import com.example.social.contract.media.UploadReceiptStatus;
import com.example.social.contract.port.UploadReceiptRegistry;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;
import java.util.UUID;

/** The upload receipts: insert, read, outcome transitions, and confirmation support. */
@Repository
@RequiredArgsConstructor
@NullMarked
public class JpaUploadReceiptRegistry implements UploadReceiptRegistry {
    private final UploadReceiptCrudRepository receipts;

    @Override
    @Transactional
    public UploadReceipt create(UploadReceipt receipt) {
        return receipts.saveAndFlush(UploadReceiptEntity.from(receipt)).toModel();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<UploadReceipt> findById(UUID id) {
        return receipts.findById(id).map(UploadReceiptEntity::toModel);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<UploadReceipt> findByUploadKey(UploadKey uploadKey) {
        return receipts.findByUploadKey(uploadKey.value()).map(UploadReceiptEntity::toModel);
    }

    @Override
    @Transactional
    public boolean transition(UUID id, UploadReceiptStatus expected, UploadReceiptStatus target) {
        return receipts.transition(id, expected, target) == 1;
    }
}
