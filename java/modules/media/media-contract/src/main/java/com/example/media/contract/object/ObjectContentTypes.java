package com.example.media.contract.object;

import java.util.Locale;
import java.util.Objects;

/**
 * Deterministic content types for worker-generated object paths, before object-key escaping.
 * The encoding still owns the entry-point type; this policy identifies the other files of an
 * output without depending on the host's MIME database. Add mappings when adding output formats.
 */
public final class ObjectContentTypes {
    private ObjectContentTypes() {
    }
//TODO putting this into the domain is questionable. verify later.

    /**
     * Unknown objects are binary, never implicitly the same type as the asset's entry point.
     */
    public static String forPath(String relativePath) {
        Objects.requireNonNull(relativePath, "relativePath");
        var dot = relativePath.lastIndexOf('.');
        if (dot <= relativePath.lastIndexOf('/'))
            return defaultContentType();
        return switch (relativePath.substring(dot + 1).toLowerCase(Locale.ROOT)) {
            case "jpg", "jpeg" -> "image/jpeg";
            case "webp" -> "image/webp";
            case "m3u8" -> "application/vnd.apple.mpegurl";
            case "mp4" -> "video/mp4";
            case "m4s" -> "video/iso.segment";
            default -> defaultContentType();
        };
    }

    public static String defaultContentType() {
        return "application/octet-stream";
    }
}