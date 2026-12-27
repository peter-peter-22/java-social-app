package com.example.media.registry.asset;

import com.example.media.contract.asset.AssetStatus;
import org.jspecify.annotations.NullMarked;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

@NullMarked
public interface AssetCrudRepository extends JpaRepository<AssetEntity, AssetEntityId> {
    /**
     * The next page of the region's status scan: the assets of the region registered after the
     * cursor, oldest first. The service query backs the periodic cleanup, so it must stay a plain
     * local index range scan: no metadata joins and no in-memory filtering.
     */
    List<AssetEntity> findAllByRegionAndStatusAndCreatedAtGreaterThanOrderByCreatedAtAsc(
            String region, AssetStatus status, Instant registeredAfter, Limit limit);

    /**
     * Moves only the region's assets that are still in the expected status. The caller compares the
     * update count with the size of the id collection, so a concurrent lifecycle step is detected
     * instead of being overwritten.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE AssetEntity a SET a.status = :target " +
            "WHERE a.region = :region AND a.id IN :ids AND a.status = :expected")
    int updateStatusAll(String region, Collection<UUID> ids, AssetStatus expected, AssetStatus target);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM AssetEntity a WHERE a.region = :region AND a.id IN :ids")
    void deleteAllByRegionAndIds(String region, Collection<UUID> ids);
}
