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
 *
 * <p>The upload id is the upload's primary key: it is the one identity of an upload and the one
 * global uniqueness check of a finalization. The upload lookup by id is the one global lookup;
 * variant and manifest child queries are region-scoped because the variant rows are regional.</p>
 */
public interface UploadRegistry {

    /**
     * Registers the final upload of a job in the insert's region. Atomic on its own: the upload id
     * is the primary key, so the first insert wins; a competing insert writes nothing and throws
     * {@link UploadIdTakenException}.
     *
     * @throws UploadIdTakenException when the upload id already has a finalized upload.
     */
    Upload registerUpload(NewUpload insert) throws UploadIdTakenException;

    /**
     * Registers variant rows in the region of their upload. Inserts only; a duplicate variant is
     * an error and writes nothing.
     */
    void registerVariants(String region, Collection<NewVariant> variants);

    /** The one global upload lookup: finds the upload row by its primary key in any region. */
    Optional<Upload> findUpload(UploadId id);

    /**
     * Returns the finalized display manifest of the upload id. Empty means the id has no finalized
     * upload, its main asset is not ready, or a variant is not ready: a partial manifest is never
     * returned. The manifest carries no object paths or credentials.
     */
    Optional<UploadManifest> findManifest(UploadId id);

    /** Finds a named variant of the upload in the region. */
    Optional<Variant> findVariant(String region, UploadId uploadId, String transformationName);

    /**
     * Returns the variants of the upload in the region, so a deletion can mark their assets before
     * the rows go away. The upload's own asset is not among them: the caller has it from the
     * upload row.
     */
    List<Variant> findVariants(String region, UploadId uploadId);

    /**
     * Deletes the variant rows of the upload in the region.
     * The caller orders this before {@link #deleteUpload}, because the variant rows reference the
     * upload row.
     */
    void deleteVariants(String region, UploadId uploadId);

    /**
     * Deletes the upload row by its global primary key. Assets are not deleted; their rows are the
     * caller's to mark deleted, and their objects are deleted separately.
     */
    void deleteUpload(UploadId uploadId);
}
