package com.example.social.registry;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.SuperBuilder;
import org.hibernate.annotations.CreationTimestamp;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.UUID;

/**
 * The {@code email_verification_token} row (SMTP deferred: in dev the raw token is logged, in tests
 * returned by a test-only seam). Hash-only storage, same rationale as the refresh sessions.
 */
@Getter
@Entity
@NoArgsConstructor
@SuperBuilder
@Table(name = "email_verification_token")
public class EmailVerificationTokenEntity {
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
    private @Nullable Instant consumedAt;
    @Column(nullable = false)
    @CreationTimestamp
    private Instant createdAt;

    public void markConsumed(Instant now) {
        this.consumedAt = now;
    }
}
