package com.example.media.contract.worker;

/**
 * The worker has no free transform slot. It is recoverable pressure, not a permanent command
 * error: a client or queue consumer may retry after another transform finishes.
 */
public class WorkerBusyException extends RecoverableException {

    public WorkerBusyException(String message) {
        super(message, null);
    }

    public WorkerBusyException(String message, Throwable cause) {
        super(message, cause);
    }
}
