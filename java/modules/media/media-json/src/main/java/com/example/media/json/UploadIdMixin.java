package com.example.media.json;

import com.fasterxml.jackson.annotation.JsonValue;

import java.util.UUID;

/**
 * Carries the JSON shape of {@code UploadId}: a plain UUID string, not an object wrapping the
 * value. The upload id is a URL path segment and a webhook field, so the wire shape is one
 * unambiguous string everywhere.
 */
abstract class UploadIdMixin {

    @JsonValue
    abstract UUID value();
}