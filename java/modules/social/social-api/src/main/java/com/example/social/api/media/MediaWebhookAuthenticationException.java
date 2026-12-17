package com.example.social.api.media;

/** A media webhook caller is not whitelisted or did not present a valid signature. */
public class MediaWebhookAuthenticationException extends RuntimeException {
    public MediaWebhookAuthenticationException(String message) {
        super(message);
    }
}
