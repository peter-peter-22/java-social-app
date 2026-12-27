package com.example.social.registry;

import org.jspecify.annotations.NullMarked;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.UUID;

@NullMarked
interface MediaAttachmentVariantCrudRepository
        extends JpaRepository<MediaAttachmentVariantEntity, MediaAttachmentVariantEntity.Id> {

    @Query("""
            SELECT v FROM MediaAttachmentVariantEntity v
            WHERE v.id.uploadId = :uploadId
            ORDER BY v.id.transformationName
            """)
    List<MediaAttachmentVariantEntity> findAllByUploadId(UUID uploadId);
}
