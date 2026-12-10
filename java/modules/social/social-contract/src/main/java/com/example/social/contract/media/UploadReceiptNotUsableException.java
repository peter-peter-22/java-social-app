package com.example.social.contract.media;

/** The receipt cannot be confirmed because it is missing or was already confirmed. */
public class UploadReceiptNotUsableException extends RuntimeException {
    public UploadReceiptNotUsableException(String message) {
        super(message);
    }
}
