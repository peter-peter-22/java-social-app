package com.example.social.api.media;

/** The caller owns no receipt with this id (404). */
public class MediaReceiptNotFoundException extends RuntimeException {
    public MediaReceiptNotFoundException(String message) {
        super(message);
    }
}
