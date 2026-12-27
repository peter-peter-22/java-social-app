package com.example.media.registry.asset;

import com.example.media.contract.asset.*;
import com.example.media.contract.port.AssetStore;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * The asset rows: registrations, metadata, and lifecycle status. Every operation is scoped to the
 * region of the region-qualified asset key {@code (region, id)}; the registration takes the region
 * from the new asset's placement.
 */
@Repository
@RequiredArgsConstructor
@NullMarked
public class JpaAssetStore implements AssetStore {
    private final AssetCrudRepository assetCrudRepository;
    private final ImageMetadataCrudRepository imageMetadataCrudRepository;
    private final VideoMetadataCrudRepository videoMetadataCrudRepository;
    private final EntityManager entityManager;

    @Override
    @Transactional
    public Asset registerAsset(NewAsset insert) {
        // The caller reserved the id because it is the object prefix, so it is assigned and not
        // generated here. The row is home in the placement region and starts finalizing.
        var entity = AssetEntity.builder()
                .region(insert.placement().homeRegion())
                .id(insert.id().value())
                .homeRegion(insert.placement().homeRegion())
                .objectBucket(insert.placement().objectBucket())
                .directory(insert.directory())
                .entryPoint(insert.entryPoint())
                .extension(insert.extension())
                .contentType(insert.contentType())
                .bytes(insert.bytes())
                .deliveryProtocol(insert.deliveryProtocol())
                .status(AssetStatus.FINALIZING)
                .objects(List.copyOf(insert.objects()))
                .build();
        entityManager.persist(entity);
        entityManager.flush();
        return entity.toModel(null, null);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Asset> findAsset(String region, AssetId id) {
        return assetCrudRepository.findById(new AssetEntityId(region, id.value())).map(entity -> entity.toModel(
                imageMetadataCrudRepository.findById(new ImageMetadataEntityId(region, id.value())).orElse(null),
                videoMetadataCrudRepository.findById(new VideoMetadataEntityId(region, id.value())).orElse(null)));
    }

    @Override
    @Transactional
    public void setImageMetadata(String region, AssetId id, ImageMetadata metadata) {
        imageMetadataCrudRepository.saveAndFlush(ImageMetadataEntity.builder()
                .region(region)
                .assetId(id.value())
                .resolutionX(metadata.width())
                .resolutionY(metadata.height())
                .build());
    }

    @Override
    @Transactional
    public void setVideoMetadata(String region, AssetId id, VideoMetadata metadata) {
        videoMetadataCrudRepository.saveAndFlush(VideoMetadataEntity.builder()
                .region(region)
                .assetId(id.value())
                .resolutionX(metadata.width())
                .resolutionY(metadata.height())
                .durationMilliseconds(Math.toIntExact(metadata.durationMs()))
                .build());
    }

    @Override
    @Transactional
    public void setStatus(String region, Collection<AssetId> ids, AssetStatus expected, AssetStatus target) {
        var values = ids.stream().map(AssetId::value).toList();
        // Only the region's assets that are still in the expected status change. A mismatch means a
        // concurrent lifecycle step won the transition, or an asset is missing: fail the caller's
        // transaction instead of writing a status it did not expect. The exception is the domain's
        // own type, because Spring turns an IllegalStateException of a repository into a data-access
        // exception and the callers need to tell a lost race from a broken write.
        if (assetCrudRepository.updateStatusAll(region, values, expected, target) != values.size()) {
            throw new AssetStatusConflictException(
                    "could not move every asset from %s to %s in region %s: they are missing or another lifecycle step changed them"
                            .formatted(expected, target, region));
        }
    }

    @Override
    @Transactional(readOnly = true)
    public List<Asset> findAssetsInStatus(String region, AssetStatus status, Instant registeredAfter, int limit) {
        // The metadata records stay unread: the cleanup only needs the placement and the objects.
        return assetCrudRepository
                .findAllByRegionAndStatusAndCreatedAtGreaterThanOrderByCreatedAtAsc(
                        region, status, registeredAfter, Limit.of(limit))
                .stream()
                .map(entity -> entity.toModel(null, null))
                .toList();
    }

    @Override
    @Transactional
    public void deleteAssets(String region, Collection<AssetId> ids) {
        assetCrudRepository.deleteAllByRegionAndIds(
                region, ids.stream().map(AssetId::value).toList());
    }
}
