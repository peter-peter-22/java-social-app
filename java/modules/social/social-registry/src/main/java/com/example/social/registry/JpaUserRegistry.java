package com.example.social.registry;

import com.example.social.contract.port.UserRegistry;
import com.example.social.contract.user.User;
import com.example.social.contract.user.UserHandle;
import com.example.social.contract.user.UserId;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

/** The public profile rows behind {@link UserRegistry}. Credentials stay in {@link SocialUserStore}. */
@Repository
@RequiredArgsConstructor
@NullMarked
public class JpaUserRegistry implements UserRegistry {
    private final UserProfileCrudRepository profiles;

    @Override
    @Transactional
    public User createUser(User user) {
        return profiles.saveAndFlush(UserProfileEntity.from(user)).toModel();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<User> findUserById(UserId id) {
        return profiles.findById(id.value()).map(UserProfileEntity::toModel);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<User> findUserByHandle(UserHandle handle) {
        return profiles.findByHandle(handle.value()).map(UserProfileEntity::toModel);
    }

    @Override
    @Transactional
    public User updateUsername(UserId id, String username) {
        var profile = profiles.findById(id.value())
                .orElseThrow(() -> new IllegalStateException("user profile is missing: " + id.value()));
        profile.updateUsername(username);
        return profiles.saveAndFlush(profile).toModel();
    }
}
