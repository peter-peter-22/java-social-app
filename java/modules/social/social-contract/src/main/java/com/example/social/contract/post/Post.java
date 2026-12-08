package com.example.social.contract.post;

import com.example.social.contract.user.UserId;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.Objects;

/**
 * A post: text authored by a user.
 *
 * <p>Replies and quotes are posts too, because they carry their own authored content. The
 * {@link PostKind} decides which pointers are legal; the canonical constructor enforces that, and
 * the named factories ({@link #original}, {@link #reply}, {@link #quote}) express the three
 * intents. A plain repost is an edge, not a post.</p>
 *
 * <p>Media attachments are intentionally not part of this type yet; they need their own model.</p>
 */
public record Post(
        PostId id,
        UserId authorId,
        PostKind kind,
        String text,
        @Nullable PostId replyToId,
        @Nullable PostId rootId,
        @Nullable PostId quotedPostId,
        PostVisibility visibility,
        Instant createdAt
) {
    /** The maximum post text length; the registry column is the same limit. */
    public static final int MAX_TEXT_LENGTH = 5000;

    public Post {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(authorId, "authorId");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(text, "text");
        Objects.requireNonNull(visibility, "visibility");
        Objects.requireNonNull(createdAt, "createdAt");
        if (text.isBlank())
            throw new IllegalArgumentException("post text must not be blank");
        if (text.length() > MAX_TEXT_LENGTH)
            throw new IllegalArgumentException("post text is longer than " + MAX_TEXT_LENGTH + " characters");
        switch (kind) {
            case ORIGINAL -> {
                if (replyToId != null || rootId != null || quotedPostId != null)
                    throw new IllegalArgumentException("an original post has no reply or quote pointers");
            }
            case REPLY -> {
                if (replyToId == null || rootId == null || quotedPostId != null)
                    throw new IllegalArgumentException("a reply needs a parent and a root, and no quote pointer");
            }
            case QUOTE -> {
                if (quotedPostId == null || replyToId != null || rootId != null)
                    throw new IllegalArgumentException("a quote needs the quoted post and no reply pointers");
            }
        }
    }

    /** A new public post with no pointers. */
    public static Post original(PostId id, UserId authorId, String text, Instant createdAt) {
        return new Post(id, authorId, PostKind.ORIGINAL, text, null, null, null, PostVisibility.PUBLIC, createdAt);
    }

    /** A new public reply to {@code parentId}; {@code rootId} is the thread root. */
    public static Post reply(PostId id, UserId authorId, String text, PostId parentId, PostId rootId,
                             Instant createdAt) {
        return new Post(id, authorId, PostKind.REPLY, text, parentId, rootId, null, PostVisibility.PUBLIC, createdAt);
    }

    /** A new public quote of {@code quotedPostId}. */
    public static Post quote(PostId id, UserId authorId, String text, PostId quotedPostId, Instant createdAt) {
        return new Post(id, authorId, PostKind.QUOTE, text, null, null, quotedPostId, PostVisibility.PUBLIC, createdAt);
    }

    /**
     * Rebuilds a stored post in the registry adapter. The same invariants apply: a persisted row
     * cannot represent a state the domain rejects.
     */
    public static Post rehydrate(PostId id, UserId authorId, PostKind kind, String text,
                                 @Nullable PostId replyToId, @Nullable PostId rootId,
                                 @Nullable PostId quotedPostId, PostVisibility visibility, Instant createdAt) {
        return new Post(id, authorId, kind, text, replyToId, rootId, quotedPostId, visibility, createdAt);
    }
}
