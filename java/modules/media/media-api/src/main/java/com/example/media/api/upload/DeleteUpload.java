package com.example.media.api.upload;

import com.example.media.contract.asset.AssetId;
import com.example.media.contract.asset.AssetStatus;
import com.example.media.contract.port.AssetStore;
import com.example.media.contract.port.UploadRegistry;
import com.example.media.contract.upload.UploadKey;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;

/**
 * The admin's delete-upload use case: forget one finalized upload.
 *
 * <p>The registry rows go away in one transaction: the variant rows first, then the upload row. The
 * process and its attempts keep their rows; the {@code upload_process.upload_id} foreign key clears
 * the process's upload reference when the upload is deleted. Assets are not deleted either: the
 * upload's asset and the assets of its variants move to {@link AssetStatus#DELETED}, so a separate
 * cleanup can delete the objects and only then the registrations.</p>
 *
 * <p>Deleting the objects is deliberately not part of this use case: the transaction must not span
 * remote storage calls, and the object cleanup retries against the object store on its own.</p>
 */
@Service
@RequiredArgsConstructor
@NullMarked
public class DeleteUpload {
    private final UploadRegistry uploadRegistry;
    private final AssetStore assetStore;
    private final TransactionTemplate transactions;

    /**
     * Deletes the upload of the key with its variants and marks their assets deleted.
     *
     * @throws UploadNotFoundException when no upload is finalized under the key (404)
     */
    public void delete(UploadKey key) {
        transactions.executeWithoutResult(_ -> {
            var upload = uploadRegistry.findUpload(key)
                    .orElseThrow(() -> new UploadNotFoundException(
                            "could not find upload with key: " + key.value()));
            var assetIds = new ArrayList<AssetId>();
            assetIds.add(upload.assetId());
            uploadRegistry.findVariants(upload.id()).forEach(variant -> assetIds.add(variant.assetId()));

            // The variant rows reference the upload row, so they go first.
            uploadRegistry.deleteVariants(upload.id());
            uploadRegistry.deleteUpload(upload.id());
            // The asset rows stay until their objects are gone; the status marks them for cleanup.
            // Only a finalized (ready) asset can be deleted: anything else is an invariant break.
            assetStore.setStatus(assetIds, AssetStatus.READY, AssetStatus.DELETED);
        });
    }
}
