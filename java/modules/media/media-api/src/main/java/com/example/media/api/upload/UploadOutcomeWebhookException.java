package com.example.media.api.upload;

/** The success outcome could not be accepted by the social webhook. The upload must fail. */
public class UploadOutcomeWebhookException extends RuntimeException {
    public UploadOutcomeWebhookException(String message, Throwable cause) {
        super(message, cause);
    }
}
