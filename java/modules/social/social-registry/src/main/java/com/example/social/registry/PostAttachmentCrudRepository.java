package com.example.social.registry;

import org.jspecify.annotations.NullMarked;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.UUID;

@NullMarked
interface PostAttachmentCrudRepository extends JpaRepository<PostAttachmentEntity, PostAttachmentEntity.Id> {

    @Query("""
            SELECT p FROM PostAttachmentEntity p
            WHERE p.id.postId = :postId
            ORDER BY p.id.position
            """)
    List<PostAttachmentEntity> findAllByPostId(UUID postId);
}
