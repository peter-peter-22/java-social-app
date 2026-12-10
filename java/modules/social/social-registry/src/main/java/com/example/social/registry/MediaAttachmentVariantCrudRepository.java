package com.example.social.registry;

import org.jspecify.annotations.NullMarked;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;

@NullMarked
interface MediaAttachmentVariantCrudRepository
        extends JpaRepository<MediaAttachmentVariantEntity, MediaAttachmentVariantEntity.Id> {

    @Query("""
            SELECT v FROM MediaAttachmentVariantEntity v
            WHERE v.id.uploadKey = :uploadKey
            ORDER BY v.id.transformationName
            """)
    List<MediaAttachmentVariantEntity> findAllByUploadKey(String uploadKey);
}
