package com.example.social.registry;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.FetchType;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.experimental.SuperBuilder;
import org.hibernate.annotations.CreationTimestamp;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.UUID;

/**
 * The {@code auth_refresh_session} row: one single-use refresh token. Only the SHA-256 hash is
 * stored (the media-api upload-token pattern): a leaked row cannot be replayed as a credential.
 * Rotation links the consumed row to its replacement via {@code rotatedTo}; revocation sets
 * {@code revokedAt}.
 */
@Getter
@Entity
@NoArgsConstructor
@SuperBuilder
@Table(name = "auth_refresh_session")
public class AuthRefreshSessionEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private SocialUserEntity user;
    @Column(nullable = false, length = 64, unique = true)
    private String tokenHash;
    @Column(nullable = false)
    private Instant expiresAt;
    private @Nullable Instant revokedAt;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "rotated_to")
    private @Nullable AuthRefreshSessionEntity rotatedTo;
    @Column(nullable = false)
    @CreationTimestamp
    private Instant createdAt;

    public void revoke(Instant now) {
        this.revokedAt = now;
    }

    public void markRotated(AuthRefreshSessionEntity replacement, Instant now) {
        this.revokedAt = now;
        this.rotatedTo = replacement;
    }
}
