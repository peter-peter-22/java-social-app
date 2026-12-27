package com.example.media.contract.object;

/**
 * A conditional staging write found an object at the target key.
 *
 * <p>Staging writes refuse to replace an existing object. Because the asset id is the object
 * prefix and no registry row exists before finalization, the caller can allocate a fresh asset id
 * and retry the write.</p>
 */
public class ObjectAlreadyExistsException extends RuntimeException {
    public ObjectAlreadyExistsException(String message) {
        super(message);
    }
}
