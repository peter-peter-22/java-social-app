package com.example.media.contract.asset;

/**
 * The lifecycle state of an asset.
 * The names are the values stored in the registry's status column; do not rename them.
 */
public enum AssetStatus {
    /**
     * The asset row exists, but the upload that owns it has not made its objects permanent yet.
     * The registration starts here: the worker writes the result objects under the asset id before
     * the completion inserts them, and the uploaded original gets its row before its object is
     * written. Some objects might already be permanent; the objects must be deleted before deleting
     * the asset registration. New uploads cannot be made.
     * An asset that stays here longer than the maximum finalization duration is a failed upload:
     * the periodic cleanup moves it to {@link #DELETED}.
     */
    FINALIZING,
    /**
     * The upload process that owns this asset finished successfully.
     * This asset is no longer the target of cleanup.
     */
    READY,
    /**
     * The upload that owned this asset was deleted, or it never finished finalizing.
     * The row stays as the record of the objects that still exist: the objects are deleted by a
     * separate cleanup, and only then can the registration be deleted too.
     */
    DELETED
}