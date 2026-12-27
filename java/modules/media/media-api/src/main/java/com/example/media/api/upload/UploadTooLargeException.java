package com.example.media.api.upload;

/**
 * The parsed upload is larger than the deployment's intake limit. It is a client error: the
 * multipart parser normally rejects it before the controller, and the upload use case repeats the
 * check with the actual parsed file size. The web layer answers 413.
 */
public class UploadTooLargeException extends IllegalArgumentException {
    public UploadTooLargeException(String message) {
        super(message);
    }
}
