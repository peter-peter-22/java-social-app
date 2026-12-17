package com.example.media.api.security;

import com.example.media.contract.upload.UploadPermissionId;

import java.time.Duration;

/** The regional use budget of upload permissions. Implementations must be atomic per permission. */
public interface UploadPermissionUsageStore {

    /**
     * Reserves one use of the permission. Throws
     * {@link com.example.media.contract.upload.UploadPermissionExhaustedException} when the budget
     * is exhausted. The entry expires after {@code ttl}.
     */
    void consume(UploadPermissionId permissionId, int maxUses, Duration ttl);
}
