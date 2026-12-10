package com.example.social.registry;

import org.jspecify.annotations.NullMarked;
import org.springframework.data.jpa.repository.JpaRepository;

@NullMarked
interface MediaAttachmentCrudRepository extends JpaRepository<MediaAttachmentEntity, String> {
}
