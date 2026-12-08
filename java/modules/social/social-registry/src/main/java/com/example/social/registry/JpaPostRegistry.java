package com.example.social.registry;

import com.example.social.contract.post.Post;
import com.example.social.contract.post.PostId;
import com.example.social.contract.post.PostVisibility;
import com.example.social.contract.port.PostRegistry;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

/** The post rows: insert with the reserved id, and read public posts by id. */
@Repository
@RequiredArgsConstructor
@NullMarked
public class JpaPostRegistry implements PostRegistry {
    private final PostCrudRepository posts;

    @Override
    @Transactional
    public Post createPost(Post post) {
        return posts.saveAndFlush(PostEntity.from(post)).toModel();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Post> findPost(PostId id) {
        return posts.findByIdAndVisibility(id.value(), PostVisibility.PUBLIC).map(PostEntity::toModel);
    }
}
