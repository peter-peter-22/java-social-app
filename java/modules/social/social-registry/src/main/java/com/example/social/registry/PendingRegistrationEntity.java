package com.example.social.registry;

import com.example.social.contract.user.User;
import com.example.social.contract.user.UserHandle;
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
 * The {@code pending_registration} row: a registration waiting for email verification. It does not
 * reference {@code social_user} because no account or public profile exists yet. Only the
 * verification token hash is stored; the raw token is sent through the email boundary once.
 */
@Getter
@Entity
@NoArgsConstructor
@SuperBuilder
@Table(name = "pending_registration")
public class PendingRegistrationEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    @Column(nullable = false, length = 320, unique = true)
    private String email;
    @Column(nullable = false, length = 255)
    private String passwordHash;
    @Column(nullable = false, length = User.MAX_USERNAME_LENGTH)
    private String username;
    @Column(nullable = false, length = UserHandle.MAX_LENGTH, unique = true)
    private String handle;
    @Column(length = User.MAX_BIO_LENGTH)
    private @Nullable String bio;
    @Column(nullable = false, length = 64, unique = true)
    private String tokenHash;
    @Column(nullable = false)
    private Instant expiresAt;
    @Column(nullable = false)
    @CreationTimestamp
    private Instant createdAt;

    /** Whether the verification token can no longer be consumed at {@code now}. */
    public boolean isExpired(Instant now) {
        return !expiresAt.isAfter(now);
    }
}