package com.example.social.api.post;

import com.example.social.api.user.UserDetails;
import com.example.social.contract.post.Post;
import com.example.social.contract.post.PostId;
import com.example.social.contract.port.MediaAttachmentRegistry;
import com.example.social.contract.port.PostRegistry;
import com.example.social.contract.port.UserRegistry;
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
    private final UserRegistry users;
    private final MediaAttachmentRegistry attachments;

    @Transactional(readOnly = true)
    public PostDetails read(PostId id) {
        Post post = posts.findPost(id).orElseThrow(() -> new PostNotFoundException(id));
        var author = users.findUserById(post.authorId())
                .orElseThrow(() -> new IllegalStateException(
                        "author profile is missing: " + post.authorId().value()));
        return new PostDetails(
                post,
                new UserDetails(author, attachments.findProfileMedia(author.id())),
                attachments.findPostAttachments(id));
    }
}
