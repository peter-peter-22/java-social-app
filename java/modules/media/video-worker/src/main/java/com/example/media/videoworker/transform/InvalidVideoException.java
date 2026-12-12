package com.example.media.videoworker.transform;

/**
 * The source is unreadable or its probed format is not in the supported video catalog.
 *
 * <p>This is deliberately an {@link IllegalArgumentException}: the worker's HTTP adapter maps it
 * to 400 and the shared failure classifier treats it as unrecoverable, so neither blocking uploads
 * nor queued commands retry it.</p>
 */
public class InvalidVideoException extends IllegalArgumentException {

    public InvalidVideoException(String message) {
        super(message);
    }

    public InvalidVideoException(String message, Throwable cause) {
        super(message, cause);
    }
}
