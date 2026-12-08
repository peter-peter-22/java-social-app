package com.example.social.contract.post;

import com.example.social.contract.user.UserId;

import java.time.Instant;
import java.util.Objects;

/**
 * A post: text authored by a user. Replies and quotes are posts too, because they carry their own
 * authored content; a plain repost is an edge ({@code post_repost}), not a post.
 *
 * <p>The three forms are the variants of this sealed interface, so a pointer that only one form
 * has is a component of that form instead of a {@code @Nullable} field on a shared record:
 * {@link OriginalPost} has no pointers, {@link ReplyPost} always has its parent and its thread
 * root, {@link QuotePost} always has the quoted post. The compiler therefore knows which pointers
 * exist and which cannot be null, and a {@code switch} over a {@link Post} is exhaustive: a new
 * form cannot be added without visiting every mapper.</p>
 *
 * <p>The persisted and wire shape stays flat: the {@code post} table and the JSON body carry
 * {@link PostKind} plus the three pointer columns, and the adapters translate between that shape
 * and these types. {@link PostKind} is the discriminator of both.</p>
 *
 * <p>Media attachments are intentionally not part of these types yet; they need their own model.</p>
 */
public sealed interface Post permits OriginalPost, ReplyPost, QuotePost {

    /** The maximum post text length; the registry column is the same limit. */
    int MAX_TEXT_LENGTH = 5000;

    PostId id();

    UserId authorId();

    String text();

    PostVisibility visibility();

    Instant createdAt();

    /** The discriminator of this form: the stored column value and the wire property. */
    PostKind kind();

    /**
     * The one post text rule: present, not blank, and no longer than {@link #MAX_TEXT_LENGTH}.
     * Every form calls it from its canonical constructor.
     *
     * @return the accepted text
     */
    static String requireValidText(String text) {
        Objects.requireNonNull(text, "text");
        if (text.isBlank())
            throw new IllegalArgumentException("post text must not be blank");
        if (text.length() > MAX_TEXT_LENGTH)
            throw new IllegalArgumentException("post text is longer than " + MAX_TEXT_LENGTH + " characters");
        return text;
    }
}
