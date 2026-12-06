package com.example.social.api.security;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * The login-time principal: loaded from the database by email, used once to check the password,
 * then discarded. Request identity afterwards comes from the JWT ({@link AuthenticatedUser}),
 * never from this object, so no session or per-request database lookup is involved.
 */
@Getter
@RequiredArgsConstructor
@NullMarked
public class SocialUserDetails implements UserDetails {
    private final UUID userId;
    private final String email;
    private final @Nullable String passwordHash;

    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        return List.of(new SimpleGrantedAuthority("ROLE_USER"));
    }

    @Override
    public String getPassword() {
        return passwordHash;
    }

    @Override
    public String getUsername() {
        return email;
    }
}
