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
import java.util.UUID;

/**
 * The {@code post} row: authored text with the reply/quote pointers of the hybrid model. A plain
 * repost has no row here (it is a {@code post_repost} edge). The id is reserved by the application.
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

    public Post toModel() {
        return Post.rehydrate(
                new PostId(id),
                new UserId(authorId),
                kind,
                text,
                replyToId == null ? null : new PostId(replyToId),
                rootId == null ? null : new PostId(rootId),
                quotedPostId == null ? null : new PostId(quotedPostId),
                visibility,
                createdAt);
    }
}
