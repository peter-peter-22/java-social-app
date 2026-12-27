package com.example.social.registry;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.SuperBuilder;

import java.io.Serializable;
import java.util.Objects;
import java.util.UUID;

/** The ordered {@code post_attachment} edge. An upload id can be attached to only one post. */
@Getter
@Entity
@NoArgsConstructor
@SuperBuilder
@Table(name = "post_attachment")
public class PostAttachmentEntity {
    @EmbeddedId
    private Id id;
    @Column(name = "upload_id", nullable = false, unique = true)
    private UUID uploadId;

    public static PostAttachmentEntity from(UUID postId, int position, UUID uploadId) {
        return PostAttachmentEntity.builder()
                .id(new Id(postId, position))
                .uploadId(uploadId)
                .build();
    }

    @Getter
    @Embeddable
    @NoArgsConstructor
    @SuperBuilder
    public static class Id implements Serializable {
        @Column(name = "post_id")
        private UUID postId;
        @Column(nullable = false)
        private int position;

        public Id(UUID postId, int position) {
            this.postId = postId;
            this.position = position;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Id id
                    && Objects.equals(postId, id.postId)
                    && position == id.position;
        }

        @Override
        public int hashCode() {
            return Objects.hash(postId, position);
        }
    }
}
