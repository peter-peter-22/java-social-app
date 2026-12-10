package com.example.social.contract.port;

import com.example.social.contract.user.User;
import com.example.social.contract.user.UserHandle;
import com.example.social.contract.user.UserId;

import java.util.Optional;

/**
 * The public user profiles. Each method is one operation that joins the caller's transaction;
 * the application service in {@code social-api} owns the transaction boundary. Credential data is
 * intentionally absent from this port.
 */
public interface UserRegistry {

    /** Inserts the public profile and returns the stored state. The identity row must exist. */
    User createUser(User user);

    /** Returns the public profile of the user. */
    Optional<User> findUserById(UserId id);

    /** Returns the public profile behind a normalized handle. */
    Optional<User> findUserByHandle(UserHandle handle);

    /** Updates the display name and returns the stored public profile. */
    User updateUsername(UserId id, String username);
}
