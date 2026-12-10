package com.example.social.registry;

import com.example.social.contract.user.User;
import com.example.social.contract.user.UserHandle;
import com.example.social.contract.user.UserId;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.SuperBuilder;
import org.jspecify.annotations.Nullable;

import java.util.UUID;

/**
 * The {@code user_profile} row: the public identity of a {@code social_user}. It has no credential
 * columns, so a public-profile read never loads a password hash or token state.
 */
@Getter
@Entity
@NoArgsConstructor
@SuperBuilder
@Table(name = "user_profile")
public class UserProfileEntity {
    @Id
    @Column(name = "user_id")
    private UUID userId;
    @Column(nullable = false, length = UserHandle.MAX_LENGTH, unique = true)
    private String handle;
    @Column(nullable = false, length = User.MAX_USERNAME_LENGTH)
    private String username;
    @Column(length = User.MAX_BIO_LENGTH)
    private @Nullable String bio;

    public static UserProfileEntity from(User user) {
        return UserProfileEntity.builder()
                .userId(user.id().value())
                .handle(user.handle().value())
                .username(user.username())
                .bio(user.bio())
                .build();
    }

    public User toModel() {
        return new User(new UserId(userId), username, new UserHandle(handle), bio);
    }
}
