package com.example.media.contract.upload;

/**
 * The state of an upload attempt.
 * The names are the values stored in the registry's status column; do not rename them.
 */
public enum UploadAttemptStatus {
    /**
     * An attempt was created and is being processed, or will fail. Initial status.
     * The async slice does not move the attempt to a processing state: cleanup runs on the
     * creation dates of the objects and assets, so the attempt stays {@code PENDING} until its
     * terminal {@code SUCCESS} or {@code FAILED}.
     */
    PENDING,
    /** The attempt resulted in the creation of an upload. */
    SUCCESS,
    /**
     * The attempt failed: the worker reported an unrecoverable error, or the retries were
     * exhausted.
     * <p>
     * Goal:
     * This state makes it possible to check if the currently active asynchronous transformation failed.
     * The client-visible check is the upload status endpoint ({@code /api/upload/status/{uploadKey}},
     * read by the {@code media-client} and the browser client).
     * TODO Open question: should a terminal failure revoke the remaining uses of the attempt's upload
     * permission (unrecoverable errors are not expected to be fixed by trying again), and if so,
     * with what false-positive tolerance? Today only start-time failures revoke; completion-time
     * and failed-poll failures do not.
     * </p>
     * */
    FAILED
}
