package com.example.media.contract.port;

import com.example.media.contract.manifest.UploadManifest;
import com.example.media.contract.upload.*;
import com.example.media.contract.variant.NewVariant;
import com.example.media.contract.variant.Variant;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * The upload lifecycle rows: processes, attempts, uploads, and variants.
 *
 * <p>Each method is a single operation that joins the caller's transaction. The finalize
 * transaction boundary belongs to the application service, not to this port: the use case orders
 * the asset-status updates, the object-store calls, and these writes into one commit. Methods
 * documented as atomic are safe to rely on even outside a wrapping transaction.</p>
 */
public interface UploadRegistry {

    /**
     * Returns the process of the key, creating it if absent, and locks it for the rest of the
     * caller's transaction. Atomic on its own.
     */
    UploadProcess openOrGetProcess(UploadKey key);

    /** Returns the process of the key without creating or locking it. */
    Optional<UploadProcess> findProcess(UploadKey key);

    /** Registers a new attempt in status {@code PENDING} and returns its id. */
    AttemptId createAttempt(NewUploadAttempt insert);

    /**
     * Makes the attempt the active attempt of its process.
     * Atomic on its own.
     *
     * @throws UploadAlreadyFinishedException when the process already has its final upload.
     */
    void activateAttempt(UploadKey key, AttemptId attemptId) throws UploadAlreadyFinishedException;

    Optional<UploadAttempt> findAttempt(AttemptId id);

    /** Closes the attempt with its terminal status and finish date. */
    void finishAttempt(AttemptId id, AttemptOutcome outcome);

    /**
     * Registers the final upload of an attempt and points the process at it.
     * Atomic on its own: the upload key must be free and the attempt must still be the active one
     * of its unfinished process, otherwise nothing is written.
     *
     * @throws UploadKeyTakenException when the key is already taken by another upload.
     * @throws AttemptNotActiveException when the attempt is not the active attempt of the process,
     *                                   or the process already has its upload.
     */
    Upload registerUpload(NewUpload insert) throws UploadKeyTakenException, AttemptNotActiveException;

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
     * Closes the {@code PENDING} attempts whose original asset is in {@link
     * com.example.media.contract.asset.AssetStatus#DELETED} or whose original asset registration is
     * already gone, with the given finish date.
     *
     * <p>The periodic asset cleanup calls this after it marks the assets of timed-out uploads
     * deleted: the attempt row is the history of the key and stays, but its status must stop
     * reporting {@code PENDING} for an upload that can no longer arrive. Idempotent, and it never
     * touches an attempt that already reached its terminal status.</p>
     *
     * @return the number of attempts that were closed
     */
    int failAttemptsOfDeletedAssets(Instant now);

    /**
     * Deletes the variant rows of the upload.
     * The caller orders this before {@link #deleteUpload}, because the variant rows reference the
     * upload row.
     */
    void deleteVariants(UploadId uploadId);

    /**
     * Deletes the upload row.
     * Rows that point at it are not deleted: the process that produced it keeps its row, with its
     * upload reference cleared by the foreign key. Assets are not deleted either; their rows are the
     * caller's to mark deleted, and their objects are deleted separately.
     */
    void deleteUpload(UploadId uploadId);
}