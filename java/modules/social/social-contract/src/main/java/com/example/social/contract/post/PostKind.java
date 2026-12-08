package com.example.social.contract.post;

/**
 * The form of a {@link Post}; each constant selects one variant of the sealed interface.
 * <ul>
 *   <li>{@link #ORIGINAL}: {@link OriginalPost}, authored content with no pointers.</li>
 *   <li>{@link #REPLY}: {@link ReplyPost}, a post that answers another post
 *       ({@code replyToId} + {@code rootId}).</li>
 *   <li>{@link #QUOTE}: {@link QuotePost}, a post that carries its own content and quotes another
 *       post.</li>
 * </ul>
 * This enum is the discriminator of the flat shapes (the {@code kind} column and the {@code kind}
 * JSON property); the domain itself does not need it to know what a post is. A plain repost is not
 * a post kind: it is an edge ({@code post_repost}), not authored content.
 */
public enum PostKind {
    ORIGINAL,
    REPLY,
    QUOTE
}
