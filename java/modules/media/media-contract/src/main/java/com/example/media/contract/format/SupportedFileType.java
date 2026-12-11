package com.example.media.contract.format;

import java.util.Arrays;
import java.util.Locale;
import java.util.Objects;

/**
 * The extensions and content type of one format an upload kind supports.
 *
 * <p>Extensions and content types are normalized here, so a policy, an upload request, and a
 * browser's declared file facts compare the same way. Extensions that identify the same format
 * belong to one entry, for example JPEG's {@code jpg} and {@code jpeg}.</p>
 */
public record SupportedFileType(String[] extensions, String contentType) {

    public SupportedFileType {
        Objects.requireNonNull(extensions, "extensions");
        if (extensions.length == 0)
            throw new IllegalArgumentException("at least one extension is required");
        var normalizedExtensions = new String[extensions.length];
        for (var index = 0; index < extensions.length; index++) {
            var extension = normalizeExtension(
                    Objects.requireNonNull(extensions[index], "extensions element"));
            if (extension.isEmpty())
                throw new IllegalArgumentException("the extension must not be blank");
            normalizedExtensions[index] = extension;
        }
        extensions = Arrays.stream(normalizedExtensions).distinct().toArray(String[]::new);
        contentType = normalizeContentType(Objects.requireNonNull(contentType, "contentType"));
        if (contentType.isEmpty())
            throw new IllegalArgumentException("the content type must not be blank");
    }

    /** One format with one extension. */
    public SupportedFileType(String extension, String contentType) {
        this(new String[]{extension}, contentType);
    }

    /** A copy of the normalized extensions; the record's array never escapes. */
    @Override
    public String[] extensions() {
        return extensions.clone();
    }

    /** Whether this format owns the normalized extension. */
    public boolean hasExtension(String extension) {
        var normalized = normalizeExtension(extension);
        for (var candidate : extensions)
            if (candidate.equals(normalized))
                return true;
        return false;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof SupportedFileType that
                && Arrays.equals(extensions, that.extensions)
                && contentType.equals(that.contentType);
    }

    @Override
    public int hashCode() {
        return 31 * Arrays.hashCode(extensions) + contentType.hashCode();
    }

    @Override
    public String toString() {
        return "SupportedFileType[extensions=" + Arrays.toString(extensions)
                + ", contentType=" + contentType + ']';
    }

    /** Lowercases an extension and removes one optional leading dot. */
    public static String normalizeExtension(String extension) {
        var normalized = extension.strip().toLowerCase(Locale.ROOT);
        return normalized.startsWith(".") ? normalized.substring(1) : normalized;
    }

    /** Trims and lowercases a content type. */
    public static String normalizeContentType(String contentType) {
        return contentType.strip().toLowerCase(Locale.ROOT);
    }
}
