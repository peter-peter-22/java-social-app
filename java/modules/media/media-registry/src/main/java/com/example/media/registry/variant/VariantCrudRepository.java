package com.example.media.registry.variant;

import org.jspecify.annotations.NullMarked;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@NullMarked
public interface VariantCrudRepository extends JpaRepository<VariantEntity, VariantEntityId> {

    Optional<VariantEntity> findByRegionAndUploadIdAndNamedTransformationId(
            String region, UUID uploadId, UUID namedTransformationId);

    List<VariantEntity> findAllByRegionAndUploadId(String region, UUID uploadId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM VariantEntity v WHERE v.region = :region AND v.uploadId = :uploadId")
    void deleteAllByRegionAndUploadId(String region, UUID uploadId);
}
