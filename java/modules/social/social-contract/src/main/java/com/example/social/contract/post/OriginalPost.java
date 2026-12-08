package com.example.social.contract.post;

import com.example.social.contract.user.UserId;

import java.time.Instant;
import java.util.Objects;

/**
 * An original post: authored content with no reply or quote pointers. The
 * {@link PostKind#ORIGINAL} form of {@link Post}.
 */
public record OriginalPost(
        PostId id,
        UserId authorId,
        String text,
        PostVisibility visibility,
        Instant createdAt
) implements Post {
    public OriginalPost {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(authorId, "authorId");
        text = Post.requireValidText(text);
        Objects.requireNonNull(visibility, "visibility");
        Objects.requireNonNull(createdAt, "createdAt");
    }

    @Override
    public PostKind kind() {
        return PostKind.ORIGINAL;
    }
}
