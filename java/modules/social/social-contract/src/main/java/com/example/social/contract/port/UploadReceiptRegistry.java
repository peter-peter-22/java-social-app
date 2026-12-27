package com.example.social.contract.port;

import com.example.social.contract.media.UploadReceipt;
import com.example.social.contract.media.UploadReceiptStatus;

import java.util.Optional;
import java.util.UUID;

/** The issued upload receipts. Each operation joins the caller's transaction. */
public interface UploadReceiptRegistry {

    /** Inserts one issued receipt. The upload id is unique. */
    UploadReceipt create(UploadReceipt receipt);

    Optional<UploadReceipt> findById(UUID id);

    Optional<UploadReceipt> findByUploadId(UUID uploadId);

    /** Moves a receipt from exactly the expected status to the target status. */
    boolean transition(UUID id, UploadReceiptStatus expected, UploadReceiptStatus target);
}
