package com.example.social.api.user;

import com.example.social.contract.port.UserRegistry;
import com.example.social.contract.user.User;
import com.example.social.contract.user.UserHandle;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The read-user use case: a missing public profile is {@link UserNotFoundException}. */
@Service
@RequiredArgsConstructor
@NullMarked
public class ReadUser {
    private final UserRegistry users;

    @Transactional(readOnly = true)
    public User read(UserHandle handle) {
        return users.findUserByHandle(handle).orElseThrow(() -> new UserNotFoundException(handle));
    }
}
