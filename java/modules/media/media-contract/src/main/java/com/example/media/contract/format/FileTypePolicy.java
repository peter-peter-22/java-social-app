package com.example.media.contract.format;

import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * The supported formats of one media kind.
 *
 * <p>Matching is shared by upload validation, social upload policies, and the media worker's
 * declared-type checks. Raw uploads do not use a policy: they accept opaque bytes and any desired
 * content type.</p>
 */
public record FileTypePolicy(Set<SupportedFileType> allowedFiles) {

    public FileTypePolicy {
        Objects.requireNonNull(allowedFiles, "allowedFiles");
        allowedFiles = Set.copyOf(allowedFiles);
    }

    /** Finds the supported format, normalizing the request's extension and content type. */
    public Optional<SupportedFileType> find(String extension, String contentType) {
        var normalizedExtension = SupportedFileType.normalizeExtension(extension);
        var normalizedContentType = SupportedFileType.normalizeContentType(contentType);
        return allowedFiles.stream()
                .filter(allowed -> allowed.hasExtension(normalizedExtension)
                        && allowed.contentType().equals(normalizedContentType))
                .findFirst();
    }

    /**
     * Returns the supported pairing or rejects an extension, content type, or pairing this media
     * kind does not accept.
     */
    public SupportedFileType requireFile(String extension, String contentType) {
        var normalizedExtension = SupportedFileType.normalizeExtension(extension);
        var normalizedContentType = SupportedFileType.normalizeContentType(contentType);
        return find(normalizedExtension, normalizedContentType)
                .orElseThrow(() -> new IllegalArgumentException(
                        "the file type is not supported: " + normalizedExtension + " / " + normalizedContentType));
    }
}
