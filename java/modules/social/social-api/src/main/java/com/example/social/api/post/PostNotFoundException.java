package com.example.social.api.post;

import com.example.social.contract.post.PostId;

/** A post that does not exist or is a deleted tombstone. Delivered as HTTP 404. */
public class PostNotFoundException extends RuntimeException {
    public PostNotFoundException(PostId id) {
        super("post not found: " + id.value());
    }
}
