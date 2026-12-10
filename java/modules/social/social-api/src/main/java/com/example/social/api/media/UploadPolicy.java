package com.example.social.api.media;

import com.example.social.contract.media.DisplayFormat;
import com.example.social.contract.media.UploadPurpose;

import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * One social upload policy. It is the server-owned authority for file types, size, transformations,
 * and display behavior; a browser only chooses the purpose and file facts, never a transformation
 * or media-service endpoint.
 */
public record UploadPolicy(
        UploadPurpose purpose,
        MediaKind mediaKind,
        DisplayFormat displayFormat,
        Set<AllowedFile> allowedFiles,
        long maxBytes,
        String incomingTransformation,
        List<String> eagerTransformations,
        boolean async
) {
    public UploadPolicy {
        allowedFiles = Set.copyOf(allowedFiles);
        eagerTransformations = List.copyOf(eagerTransformations);
    }

    public AllowedFile requireFile(String extension, String contentType) {
        var normalizedExtension = normalizeExtension(extension);
        var normalizedContentType = contentType.strip().toLowerCase(Locale.ROOT);
        return allowedFiles.stream()
                .filter(allowed -> allowed.extension().equals(normalizedExtension)
                        && allowed.contentType().equals(normalizedContentType))
                .findFirst()
                .orElseThrow(() -> new MediaAttachmentRejectedException(
                        "the file type is not allowed for " + purpose + ": "
                                + normalizedExtension + " / " + normalizedContentType));
    }

    public static String normalizeExtension(String extension) {
        var normalized = extension.strip().toLowerCase(Locale.ROOT);
        return normalized.startsWith(".") ? normalized.substring(1) : normalized;
    }

    public static String normalizeContentType(String contentType) {
        return contentType.strip().toLowerCase(Locale.ROOT);
    }

    public enum MediaKind {
        IMAGE,
        VIDEO
    }

    public record AllowedFile(String extension, String contentType) {
    }
}
