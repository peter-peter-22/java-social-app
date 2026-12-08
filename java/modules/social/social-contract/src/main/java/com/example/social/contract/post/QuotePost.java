package com.example.social.contract.post;

import com.example.social.contract.user.UserId;

import java.time.Instant;
import java.util.Objects;

/**
 * A quote: a post that carries its own content and quotes {@code quotedPostId}. The
 * {@link PostKind#QUOTE} form of {@link Post}. The quoted post is mandatory; a quote has no reply
 * pointers.
 */
public record QuotePost(
        PostId id,
        UserId authorId,
        String text,
        PostId quotedPostId,
        PostVisibility visibility,
        Instant createdAt
) implements Post {
    public QuotePost {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(authorId, "authorId");
        text = Post.requireValidText(text);
        Objects.requireNonNull(quotedPostId, "quotedPostId");
        Objects.requireNonNull(visibility, "visibility");
        Objects.requireNonNull(createdAt, "createdAt");
    }

    @Override
    public PostKind kind() {
        return PostKind.QUOTE;
    }
}
