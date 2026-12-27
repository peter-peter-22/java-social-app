package com.example.media.registry.asset;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ImageMetadataCrudRepository extends JpaRepository<ImageMetadataEntity, ImageMetadataEntityId> {
}
