package com.example.social.api.user;

import com.example.social.contract.user.UserHandle;

/** A public profile that does not exist. Delivered as HTTP 404. */
public class UserNotFoundException extends RuntimeException {
    public UserNotFoundException(UserHandle handle) {
        super("user not found: " + handle.value());
    }
}
