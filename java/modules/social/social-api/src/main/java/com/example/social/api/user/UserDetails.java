package com.example.social.api.user;

import com.example.social.contract.media.ProfileMedia;
import com.example.social.contract.user.User;
import org.jspecify.annotations.NullMarked;

/** The public user plus the current profile media snapshots. */
@NullMarked
public record UserDetails(User user, ProfileMedia media) {
}
