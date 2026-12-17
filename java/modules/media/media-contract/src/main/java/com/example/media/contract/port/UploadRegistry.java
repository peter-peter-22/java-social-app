package com.example.media.contract.port;

import com.example.media.contract.manifest.UploadManifest;
import com.example.media.contract.upload.*;
import com.example.media.contract.variant.NewVariant;
import com.example.media.contract.variant.Variant;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * The upload rows: uploads and variants.
 *
 * <p>Each method is a single operation that joins the caller's transaction. The finalize
 * transaction boundary belongs to the application service, not to this port: the use case orders
 * the asset-status updates, the object-store calls, and these writes into one commit. Methods
 * documented as atomic are safe to rely on even outside a wrapping transaction.</p>
 */
public interface UploadRegistry {

    /**
     * Registers the final upload of a job. Atomic on its own: the first insert under the upload
     * key wins; a competing insert writes nothing and throws {@link UploadKeyTakenException}.
     *
     * @throws UploadKeyTakenException when the key is already taken by another upload.
     */
    Upload registerUpload(NewUpload insert) throws UploadKeyTakenException;

    /** Registers variant rows. Inserts only; a duplicate variant is an error and writes nothing. */
    void registerVariants(Collection<NewVariant> variants);

    Optional<Upload> findUpload(UploadKey key);

    /**
     * Returns the finalized display manifest of the key. Empty means the key has no finalized
     * upload, its main asset is not ready, or a variant is not ready: a partial manifest is never
     * returned. The manifest carries no object paths or credentials.
     */
    Optional<UploadManifest> findManifest(UploadKey key);

    Optional<Variant> findVariant(UploadKey key, String transformationName);

    /**
     * Returns the variants of the upload, so a deletion can mark their assets before the rows go
     * away. The upload's own asset is not among them: the caller has it from the upload row.
     */
    List<Variant> findVariants(UploadId uploadId);

    /**
     * Deletes the variant rows of the upload.
     * The caller orders this before {@link #deleteUpload}, because the variant rows reference the
     * upload row.
     */
    void deleteVariants(UploadId uploadId);

    /**
     * Deletes the upload row. Assets are not deleted; their rows are the caller's to mark deleted,
     * and their objects are deleted separately.
     */
    void deleteUpload(UploadId uploadId);
}