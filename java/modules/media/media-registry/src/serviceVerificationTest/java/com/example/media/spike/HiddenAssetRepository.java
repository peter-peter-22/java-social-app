package com.example.media.spike;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface HiddenAssetRepository extends JpaRepository<HiddenAssetEntity, UUID> {

    List<HiddenAssetEntity> findAllByRegion(String region);

    Optional<HiddenAssetEntity> findByRegionAndId(String region, UUID id);
}
