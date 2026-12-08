package com.example.social.contract.post;

import com.example.social.contract.user.UserId;

import java.time.Instant;
import java.util.Objects;

/**
 * A reply: a post that answers {@code replyToId}, inside the thread rooted at {@code rootId}. The
 * {@link PostKind#REPLY} form of {@link Post}. Both pointers are mandatory, so neither can be null
 * where a reply is handled.
 */
public record ReplyPost(
        PostId id,
        UserId authorId,
        String text,
        PostId replyToId,
        PostId rootId,
        PostVisibility visibility,
        Instant createdAt
) implements Post {
    public ReplyPost {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(authorId, "authorId");
        text = Post.requireValidText(text);
        Objects.requireNonNull(replyToId, "replyToId");
        Objects.requireNonNull(rootId, "rootId");
        Objects.requireNonNull(visibility, "visibility");
        Objects.requireNonNull(createdAt, "createdAt");
    }

    @Override
    public PostKind kind() {
        return PostKind.REPLY;
    }
}
