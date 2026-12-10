package com.example.social.api.media;

/** The request or media manifest is valid HTTP but cannot be attached (400). */
public class MediaAttachmentRejectedException extends RuntimeException {
    public MediaAttachmentRejectedException(String message) {
        super(message);
    }
}
