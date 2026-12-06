package com.example.social.api.auth;

import org.jspecify.annotations.NullMarked;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * The login is well formed but the email is not verified yet: 403, so it is distinguishable from
 * bad credentials (401) without leaking which half of the credential failed.
 */
@ResponseStatus(HttpStatus.FORBIDDEN)
@NullMarked
public class EmailNotVerifiedException extends RuntimeException {
    public EmailNotVerifiedException() {
        super("email is not verified");
    }
}
