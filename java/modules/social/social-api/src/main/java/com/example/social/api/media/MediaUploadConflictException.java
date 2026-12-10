package com.example.social.api.media;

/** A valid receipt is already used or its upload is not finalized and ready (409). */
public class MediaUploadConflictException extends RuntimeException {
    public MediaUploadConflictException(String message) {
        super(message);
    }

    public MediaUploadConflictException(String message, Throwable cause) {
        super(message, cause);
    }
}
