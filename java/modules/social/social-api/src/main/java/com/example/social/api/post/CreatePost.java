package com.example.social.api.post;

import com.example.social.contract.post.OriginalPost;
import com.example.social.contract.post.Post;
import com.example.social.contract.post.PostId;
import com.example.social.contract.post.PostVisibility;
import com.example.social.contract.port.PostRegistry;
import com.example.social.contract.port.UserRegistry;
import com.example.social.contract.user.UserId;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;

/**
 * The create-post use case: mints a public original post owned by the caller and composes its
 * public author. The transaction boundary is here; the registries join it.
 */
@Service
@RequiredArgsConstructor
@NullMarked
public class CreatePost {
    private final PostRegistry posts;
    private final UserRegistry users;
    private final Clock clock;

    @Transactional
    public PostDetails create(UserId authorId, String text) {
        var author = users.findUserById(authorId)
                .orElseThrow(() -> new IllegalStateException("author profile is missing: " + authorId.value()));
        Post post = posts.createPost(
                new OriginalPost(PostId.generate(), authorId, text, PostVisibility.PUBLIC, clock.instant()));
        return new PostDetails(post, author);
    }
}
