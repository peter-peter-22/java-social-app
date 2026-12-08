package com.example.social.registry;

import com.example.social.contract.post.PostVisibility;
import org.jspecify.annotations.NullMarked;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

/** The post rows: lookup by id, filtered to a visibility state. */
@NullMarked
interface PostCrudRepository extends JpaRepository<PostEntity, UUID> {
    Optional<PostEntity> findByIdAndVisibility(UUID id, PostVisibility visibility);
}
