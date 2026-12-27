package com.example.social.contract.media;

/** The social upload receipt states. A receipt can confirm exactly once. */
public enum UploadReceiptStatus {
    /** The permission was issued; no terminal media outcome has been recorded. */
    ISSUED,
    /** The media success webhook was accepted; the upload is ready for confirmation. */
    READY,
    /** The receipt has been confirmed and attached exactly once. */
    CONFIRMED,
    /** The media failure webhook reported that the async transformation failed. */
    FAILED,
    /** The receipt was abandoned past its retention and its media upload was scheduled for deletion. */
    EXPIRED
}
