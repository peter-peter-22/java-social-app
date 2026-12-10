package com.example.social.api.web;

import com.example.social.api.post.PostDetails;
import com.example.social.api.user.UserDetails;
import com.example.social.contract.media.MediaAttachment;
import com.example.social.contract.post.OriginalPost;
import com.example.social.contract.post.Post;
import com.example.social.contract.post.PostId;
import com.example.social.contract.post.QuotePost;
import com.example.social.contract.post.ReplyPost;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.List;

/**
 * The reusable post view. The flat wire shape carries the {@code kind} plus the pointers of that
 * form, while the domain keeps one type per form. Every post-facing endpoint uses this shape.
 */
public record PostResponse(
        String id,
        String kind,
        String text,
        UserResponse author,
        @Nullable String replyToId,
        @Nullable String rootId,
        @Nullable String quotedPostId,
        Instant createdAt,
        List<MediaAttachmentResponse> attachments) {

    public static PostResponse of(PostDetails details) {
        Post post = details.post();
        return switch (post) {
            case OriginalPost ignored -> of(
                    post, details.author(), details.attachments(), null, null, null);
            case ReplyPost reply -> of(
                    post, details.author(), details.attachments(), reply.replyToId(), reply.rootId(), null);
            case QuotePost quote -> of(
                    post, details.author(), details.attachments(), null, null, quote.quotedPostId());
        };
    }

    private static PostResponse of(Post post, UserDetails author, List<MediaAttachment> attachments,
                                   @Nullable PostId replyToId, @Nullable PostId rootId,
                                   @Nullable PostId quotedPostId) {
        return new PostResponse(
                post.id().value().toString(),
                post.kind().name(),
                post.text(),
                UserResponse.of(author),
                stringOf(replyToId),
                stringOf(rootId),
                stringOf(quotedPostId),
                post.createdAt(),
                attachments.stream().map(MediaAttachmentResponse::of).toList());
    }

    private static @Nullable String stringOf(@Nullable PostId id) {
        return id == null ? null : id.value().toString();
    }
}
