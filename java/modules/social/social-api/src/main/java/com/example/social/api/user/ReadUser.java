package com.example.social.api.user;

import com.example.social.contract.port.MediaAttachmentRegistry;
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
    private final MediaAttachmentRegistry attachments;

    @Transactional(readOnly = true)
    public UserDetails read(UserHandle handle) {
        User user = users.findUserByHandle(handle).orElseThrow(() -> new UserNotFoundException(handle));
        return new UserDetails(user, attachments.findProfileMedia(user.id()));
    }

    @Transactional(readOnly = true)
    public UserDetails read(User user) {
        return new UserDetails(user, attachments.findProfileMedia(user.id()));
    }
}
