package com.example.social.contract.post;

/**
 * What a post is:
 * <ul>
 *   <li>{@link #ORIGINAL}: authored content with no reply or quote pointers.</li>
 *   <li>{@link #REPLY}: a post that answers another post ({@code replyToId} + {@code rootId}).</li>
 *   <li>{@link #QUOTE}: a post that carries its own content and quotes another post.</li>
 * </ul>
 * A plain repost is not a post kind: it is an edge ({@code post_repost}), not authored content.
 */
public enum PostKind {
    ORIGINAL,
    REPLY,
    QUOTE
}
