package com.example.media.api.upload;

import com.example.media.contract.asset.AssetId;
import com.example.media.contract.asset.AssetStatus;
import com.example.media.contract.port.AssetStore;
import com.example.media.contract.port.UploadRegistry;
import com.example.media.contract.upload.UploadId;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NullMarked;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;

/**
 * The admin's delete-upload use case: forget one finalized upload.
 *
 * <p>The registry rows go away in one transaction: the variant rows first, then the upload row.
 * There are no process or attempt rows, so the key is immediately free for a new upload. Assets are
 * not deleted either: the upload's asset and the assets of its variants move to
 * {@link AssetStatus#DELETED}, so a separate cleanup can delete the objects and only then the
 * registrations.</p>
 *
 * <p>Deleting the objects is deliberately not part of this use case: the transaction must not span
 * remote storage calls, and the object cleanup retries against the object store on its own.</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
@NullMarked
public class DeleteUpload {
    private final UploadRegistry uploadRegistry;
    private final AssetStore assetStore;
    private final TransactionTemplate transactions;

    /**
     * Deletes the upload of the key with its variants and marks their assets deleted.
     * The upload row goes away immediately; objects follow via cleanup.
     *
     * @throws UploadNotFoundException when no upload is finalized under the id (404)
     */
    public void delete(UploadId uploadId) {
        var summary = transactions.execute(_ -> {
            var upload = uploadRegistry.findUpload(uploadId)
                    .orElseThrow(() -> new UploadNotFoundException(
                            "could not find upload with id: " + uploadId.value()));
            var assetIds = new ArrayList<AssetId>();
            assetIds.add(upload.assetId());
            uploadRegistry.findVariants(upload.region(), upload.id()).forEach(variant -> assetIds.add(variant.assetId()));

            // The variant rows reference the upload row, so they go first.
            uploadRegistry.deleteVariants(upload.region(), upload.id());
            uploadRegistry.deleteUpload(upload.id());
            // The asset rows stay until their objects are gone; the status marks them for cleanup.
            // Only a finalized (ready) asset can be deleted: anything else is an invariant break.
            assetStore.setStatus(upload.region(), assetIds, AssetStatus.READY, AssetStatus.DELETED);
            return new DeletedUpload(upload.region(), assetIds.size());
        });
        if (summary != null)
            log.info("Upload deleted uploadId={} region={} assets={}",
                    uploadId.value(), summary.region(), summary.assets());
    }

    private record DeletedUpload(String region, int assets) {
    }
}
