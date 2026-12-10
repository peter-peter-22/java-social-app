package com.example.social.contract.media;

import java.util.Objects;
import java.util.regex.Pattern;

/** The client-chosen media upload key; validated with the same rule as the media service. */
public record UploadKey(String value) {
    private static final Pattern ALLOWED = Pattern.compile("[A-Za-z0-9_-]+");

    public UploadKey {
        Objects.requireNonNull(value, "value");
        if (value.isBlank())
            throw new IllegalArgumentException("upload key must not be blank");
        if (value.length() > 100)
            throw new IllegalArgumentException("upload key is longer than 100 characters: " + value);
        if (!ALLOWED.matcher(value).matches())
            throw new IllegalArgumentException(
                    "upload key may only contain A-Z, a-z, 0-9, '_' and '-': " + value);
    }
}
