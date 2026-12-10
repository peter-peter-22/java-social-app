package com.example.social.api.post;

import com.example.social.api.user.UserDetails;
import com.example.social.contract.media.MediaAttachment;
import com.example.social.contract.post.Post;
import org.jspecify.annotations.NullMarked;

import java.util.List;

/**
 * The application-level read model of a post with its public author and attachment snapshots.
 * Keeping the composition out of the domain {@link Post} lets persistence remain author-id based
 * while every post-facing use case returns the same renderable data.
 */
@NullMarked
public record PostDetails(Post post, UserDetails author, List<MediaAttachment> attachments) {
    public PostDetails {
        attachments = List.copyOf(attachments);
    }
}
