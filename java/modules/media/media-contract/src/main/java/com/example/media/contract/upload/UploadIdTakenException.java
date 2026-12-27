package com.example.media.contract.upload;

/** An upload with the given upload id is already finalized; the first insert wins. */
public class UploadIdTakenException extends RuntimeException {
    public UploadIdTakenException(String message) {
        super(message);
    }
}