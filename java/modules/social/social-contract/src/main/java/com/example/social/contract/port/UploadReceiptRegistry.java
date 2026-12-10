package com.example.social.contract.port;

import com.example.social.contract.media.UploadReceipt;

import java.util.Optional;
import java.util.UUID;

/** The issued upload receipts. Each operation joins the caller's transaction. */
public interface UploadReceiptRegistry {

    /** Inserts one issued receipt. The upload key and media permission id are unique. */
    UploadReceipt create(UploadReceipt receipt);

    Optional<UploadReceipt> findById(UUID id);
}
