package com.example.media.contract.port;

import com.example.media.contract.asset.*;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * The asset rows: registrations, metadata, and lifecycle status.
 * Assets are immutable once {@link AssetStatus#READY}; updates only move status and attach
 * metadata during the upload that produced the asset.
 *
 * <p>Asset identity is region-scoped: the key is {@code (region, assetId)}. Every lookup,
 * metadata write, status transition, cleanup scan, and deletion takes the region; no operation
 * addresses an asset by id alone. {@link #registerAsset(NewAsset)} takes the region from the
 * asset's placement.</p>
 */
public interface AssetStore {

    /**
     * Registers the asset in status {@link AssetStatus#FINALIZING} in the region of its placement.
     * The id must be reserved before the objects are written, because the asset id is the object
     * prefix. The registration is an insert only: an id that is already registered in the region
     * fails.
     */
    Asset registerAsset(NewAsset insert);

    Optional<Asset> findAsset(String region, AssetId id);

    /** Attaches the recorded image metadata of the asset in the region. */
    void setImageMetadata(String region, AssetId id, ImageMetadata metadata);

    /** Attaches the recorded video metadata of the asset in the region. */
    void setVideoMetadata(String region, AssetId id, VideoMetadata metadata);

    /**
     * The assets of the given region and status registered strictly after {@code registeredAfter},
     * oldest registration first, at most {@code limit} rows. The scan runs per region so it only
     * reads the local status range. The metadata records are not read: the lifecycle steps only
     * need the placement and the registered objects.
     *
     * <p>The registration date is the cursor of a batched scan: pass {@link Instant#EPOCH} for the
     * first page and {@link Asset#createdAt()} of the last row for the next one. A keyset cursor keeps
     * a failing asset from holding its page forever, and an asset skipped by a shared timestamp is
     * simply seen by the next full scan.</p>
     *
     * @param limit the page size; must be positive (the policy record validates the configured size)
     */
    List<Asset> findAssetsInStatus(String region, AssetStatus status, Instant registeredAfter, int limit);

    /**
     * Moves the assets of the region from the expected status to the target status.
     *
     * <p>Atomic and idempotent: only the assets that are still in the expected status change, so a
     * concurrent lifecycle step either wins the transition or changes nothing. This is the guard
     * that keeps a cleaned-up asset from being finalized later.</p>
     *
     * @throws AssetStatusConflictException when any given asset is not in the expected status;
     *                                      nothing is written in that case
     */
    void setStatus(String region, Collection<AssetId> ids, AssetStatus expected, AssetStatus target);

    /** Complete deletion of the asset registrations of the region. Their objects must be deleted separately. */
    void deleteAssets(String region, Collection<AssetId> ids);
}
