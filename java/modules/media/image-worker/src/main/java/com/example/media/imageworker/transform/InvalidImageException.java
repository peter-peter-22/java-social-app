package com.example.media.imageworker.transform;

/**
 * The source is unreadable or its decoded format is not in the supported image catalog.
 *
 * <p>This is deliberately an {@link IllegalArgumentException}: the worker's HTTP adapter maps it
 * to 400 and the shared failure classifier treats it as unrecoverable, so neither blocking uploads
 * nor queued commands retry it.</p>
 */
public class InvalidImageException extends IllegalArgumentException {

    public InvalidImageException(String message, Throwable cause) {
        super(message, cause);
    }
}
