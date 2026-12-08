package com.example.social.api.post;

import com.example.social.contract.post.Post;
import com.example.social.contract.post.PostId;
import com.example.social.contract.port.PostRegistry;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The read-post use case: a missing or deleted post is {@link PostNotFoundException}. */
@Service
@RequiredArgsConstructor
@NullMarked
public class ReadPost {
    private final PostRegistry posts;

    @Transactional(readOnly = true)
    public Post read(PostId id) {
        return posts.findPost(id).orElseThrow(() -> new PostNotFoundException(id));
    }
}
