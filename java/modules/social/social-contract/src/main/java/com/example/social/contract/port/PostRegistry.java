package com.example.social.contract.port;

import com.example.social.contract.post.Post;
import com.example.social.contract.post.PostId;

import java.util.Optional;

/**
 * The post rows. Each method is one operation that joins the caller's transaction; the
 * application service in {@code social-api} owns the transaction boundary.
 */
public interface PostRegistry {

    /** Inserts the post and returns the stored state. */
    Post createPost(Post post);

    /** Returns the public (non-deleted) post. */
    Optional<Post> findPost(PostId id);
}
