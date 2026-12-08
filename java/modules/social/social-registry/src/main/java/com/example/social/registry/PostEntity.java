package com.example.social.registry;

import com.example.social.contract.post.*;
import com.example.social.contract.user.UserId;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.SuperBuilder;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * The {@code post} row: authored text with the reply/quote pointer columns of the hybrid model. A
 * plain repost has no row here (it is a {@code post_repost} edge). The id is reserved by the
 * application.
 *
 * <p>The row is flat (a {@link PostKind} discriminator plus three nullable pointers) while the
 * domain has one type per form, so this adapter owns both directions of that translation. The
 * switches are over sealed types, so a new form cannot be forgotten here.</p>
 */
@Getter
@Entity
@NoArgsConstructor
@SuperBuilder
@Table(name = "post")
public class PostEntity {
    @Id
    private UUID id;
    @Column(name = "author_id", nullable = false)
    private UUID authorId;
    @Column(nullable = false, length = 16)
    @Enumerated(EnumType.STRING)
    private PostKind kind;
    @Column(name = "body", nullable = false, length = Post.MAX_TEXT_LENGTH)
    private String text;
    @Column(name = "reply_to_id")
    private @Nullable UUID replyToId;
    @Column(name = "root_id")
    private @Nullable UUID rootId;
    @Column(name = "quoted_post_id")
    private @Nullable UUID quotedPostId;
    @Column(nullable = false, length = 16)
    @Enumerated(EnumType.STRING)
    private PostVisibility visibility;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    /** The row of {@code post}; the pointer columns follow the form. */
    public static PostEntity from(Post post) {
        var entity = PostEntity.builder()
                .id(post.id().value())
                .authorId(post.authorId().value())
                .kind(post.kind())
                .text(post.text())
                .visibility(post.visibility())
                .createdAt(post.createdAt());
        switch (post) {
            case OriginalPost ignored -> {
            }
            case ReplyPost reply -> entity
                    .replyToId(reply.replyToId().value())
                    .rootId(reply.rootId().value());
            case QuotePost quote -> entity
                    .quotedPostId(quote.quotedPostId().value());
        }
        return entity.build();
    }

    /**
     * The stored post. A row whose pointers do not match its kind violates the {@code post_shape}
     * constraint, so it fails here instead of entering the domain.
     */
    public Post toModel() {
        var id = new PostId(this.id);
        var authorId = new UserId(this.authorId);
        return switch (kind) {
            case ORIGINAL -> new OriginalPost(id, authorId, text, visibility, createdAt);
            case REPLY -> new ReplyPost(id, authorId, text,
                    new PostId(requirePointer(replyToId, "reply_to_id")),
                    new PostId(requirePointer(rootId, "root_id")),
                    visibility, createdAt);
            case QUOTE -> new QuotePost(id, authorId, text,
                    new PostId(requirePointer(quotedPostId, "quoted_post_id")),
                    visibility, createdAt);
        };
    }

    private static UUID requirePointer(@Nullable UUID value, String column) {
        return Objects.requireNonNull(value, "post row violates post_shape: " + column + " is null");
    }
}
