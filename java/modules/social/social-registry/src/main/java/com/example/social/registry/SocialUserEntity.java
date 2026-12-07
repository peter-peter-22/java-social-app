package com.example.social.registry;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.SuperBuilder;
import org.hibernate.annotations.CreationTimestamp;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.UUID;

/**
 * The {@code social_user} row. {@code passwordHash} is null for provider-only accounts
 * (Google login links {@code oauth_account} to this row instead). Email comparison is the
 * caller's job: CockroachDB has no CITEXT, so the service lowercases before lookup.
 */
@Getter
@Entity
@NoArgsConstructor
@SuperBuilder
@Table(name = "social_user")
public class SocialUserEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    @Column(nullable = false, length = 320, unique = true)
    private String email;
    @Column(length = 255)
    private @Nullable String passwordHash;
    private @Nullable Instant emailVerifiedAt;
    @Column(nullable = false)
    @CreationTimestamp
    private Instant createdAt;

    public void markEmailVerified(Instant now) {
        this.emailVerifiedAt = now;
    }
}
