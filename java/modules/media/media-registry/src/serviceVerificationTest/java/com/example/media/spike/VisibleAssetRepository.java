package com.example.media.spike;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface VisibleAssetRepository extends JpaRepository<VisibleAssetEntity, VisibleAssetEntity.Key> {

    List<VisibleAssetEntity> findAllByRegion(String region);

    Optional<VisibleAssetEntity> findByRegionAndId(String region, UUID id);
}
