package com.example.media.contract.upload;

/** The status of an upload key as exposed by the administrative status read. */
public enum UploadStatus {
    /** An upload has not finalized under the key yet. */
    PENDING,
    /** The upload is finalized and readable. */
    SUCCESS,
    /** The upload failed and will not become readable. */
    FAILED
}