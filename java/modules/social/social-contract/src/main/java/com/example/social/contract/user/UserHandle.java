package com.example.social.contract.user;

import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * The public handle of a user: unique, normalized, and safe as a URL path segment. The canonical
 * constructor is the one normalization rule, so registration and lookup cannot disagree about
 * casing or whitespace. Clients may render it with a leading {@code @}; the stored value omits it.
 */
public record UserHandle(String value) {
    public static final int MIN_LENGTH = 3;
    public static final int MAX_LENGTH = 40;
    private static final Pattern VALID = Pattern.compile("[a-z0-9][a-z0-9_]*");

    public UserHandle {
        Objects.requireNonNull(value, "value");
        value = value.strip().toLowerCase(Locale.ROOT);
        if (value.length() < MIN_LENGTH || value.length() > MAX_LENGTH || !VALID.matcher(value).matches())
            throw new IllegalArgumentException("handle must be "
                    + MIN_LENGTH + "-" + MAX_LENGTH + " lowercase letters, digits, or underscores");
    }
}
