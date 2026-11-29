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
 * The asset rows: registrations, metadata, and lifecycle status.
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
        // generated here. The row starts finalizing: the upload that owns it has not made the
        // objects permanent yet.
        var entity = AssetEntity.builder()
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
    public Optional<Asset> findAsset(AssetId id) {
        return assetCrudRepository.findById(id.value()).map(entity -> entity.toModel(
                imageMetadataCrudRepository.findById(id.value()).orElse(null),
                videoMetadataCrudRepository.findById(id.value()).orElse(null)));
    }

    @Override
    @Transactional
    public void setImageMetadata(AssetId id, ImageMetadata metadata) {
        imageMetadataCrudRepository.saveAndFlush(ImageMetadataEntity.builder()
                .asset(assetCrudRepository.getReferenceById(id.value()))
                .resolutionX(metadata.width())
                .resolutionY(metadata.height())
                .build());
    }

    @Override
    @Transactional
    public void setVideoMetadata(AssetId id, VideoMetadata metadata) {
        videoMetadataCrudRepository.saveAndFlush(VideoMetadataEntity.builder()
                .asset(assetCrudRepository.getReferenceById(id.value()))
                .resolutionX(metadata.width())
                .resolutionY(metadata.height())
                .durationMilliseconds(Math.toIntExact(metadata.durationMs()))
                .build());
    }

    @Override
    @Transactional
    public void setStatus(Collection<AssetId> ids, AssetStatus expected, AssetStatus target) {
        var values = ids.stream().map(AssetId::value).toList();
        // Only the assets that are still in the expected status change. A mismatch means a
        // concurrent lifecycle step won the transition, or an asset is missing: fail the caller's
        // transaction instead of writing a status it did not expect. The exception is the domain's
        // own type, because Spring turns an IllegalStateException of a repository into a data-access
        // exception and the callers need to tell a lost race from a broken write.
        if (assetCrudRepository.updateStatusAll(values, expected, target) != values.size()) {
            throw new AssetStatusConflictException(
                    "could not move every asset from %s to %s: they are missing or another lifecycle step changed them"
                            .formatted(expected, target));
        }
    }

    @Override
    @Transactional(readOnly = true)
    public List<Asset> findAssetsInStatus(AssetStatus status, Instant registeredAfter, int limit) {
        // The metadata records stay unread: the cleanup only needs the placement and the objects.
        return assetCrudRepository
                .findAllByStatusAndCreatedAtGreaterThanOrderByCreatedAtAsc(status, registeredAfter, Limit.of(limit))
                .stream()
                .map(entity -> entity.toModel(null, null))
                .toList();
    }

    @Override
    @Transactional
    public void deleteAssets(Collection<AssetId> ids) {
        assetCrudRepository.deleteAll(ids.stream().map(AssetId::value).toList());
    }
}
