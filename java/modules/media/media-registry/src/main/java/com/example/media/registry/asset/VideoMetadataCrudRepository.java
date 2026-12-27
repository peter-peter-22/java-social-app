package com.example.media.registry.asset;

import org.springframework.data.jpa.repository.JpaRepository;

public interface VideoMetadataCrudRepository extends JpaRepository<VideoMetadataEntity, VideoMetadataEntityId> {
}
