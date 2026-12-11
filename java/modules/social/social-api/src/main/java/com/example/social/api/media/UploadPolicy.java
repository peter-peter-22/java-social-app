package com.example.social.api.media;

import com.example.media.contract.format.FileTypePolicy;
import com.example.media.contract.format.SupportedFileType;
import com.example.social.contract.media.DisplayFormat;
import com.example.social.contract.media.UploadPurpose;

import java.util.List;

/**
 * One social upload policy. It is the server-owned authority for file types, size, transformations,
 * and display behavior; a browser only chooses the purpose and file facts, never a transformation
 * or media-service endpoint.
 */
public record UploadPolicy(
        UploadPurpose purpose,
        MediaKind mediaKind,
        DisplayFormat displayFormat,
        FileTypePolicy allowedFiles,
        long maxBytes,
        String incomingTransformation,
        List<String> eagerTransformations,
        boolean async
) {
    public UploadPolicy {
        eagerTransformations = List.copyOf(eagerTransformations);
    }

    public SupportedFileType requireFile(String extension, String contentType) {
        return allowedFiles.find(extension, contentType)
                .orElseThrow(() -> new MediaAttachmentRejectedException(
                        "the file type is not allowed for " + purpose + ": "
                                + SupportedFileType.normalizeExtension(extension) + " / "
                                + SupportedFileType.normalizeContentType(contentType)));
    }

    public enum MediaKind {
        IMAGE,
        VIDEO
    }
}
