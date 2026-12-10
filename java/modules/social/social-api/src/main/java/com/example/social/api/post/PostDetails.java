package com.example.social.api.post;

import com.example.social.contract.post.Post;
import com.example.social.contract.user.User;
import org.jspecify.annotations.NullMarked;

/**
 * The application-level read model of a post with its public author. Keeping the composition out
 * of the domain {@link Post} lets persistence remain author-id based while every post-facing use
 * case returns the same renderable data.
 */
@NullMarked
public record PostDetails(Post post, User author) {
}
