package com.example.social.api.media;

/** The media service could not answer; the operation is safe to retry (503). */
public class MediaServiceUnavailableException extends RuntimeException {
    public MediaServiceUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
