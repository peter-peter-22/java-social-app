package com.example.media.contract.format;

import java.util.Set;

/**
 * The image formats this service accepts as transformation inputs.
 *
 * <p>This is deliberately narrower than everything libvips can decode. Optional, scientific,
 * document, and ImageMagick-backed loaders are not enabled implicitly. {@code jpg} and {@code jpeg}
 * are two extensions of the same JPEG format.</p>
 */
public final class ImageInputFormats {

    public static final SupportedFileType JPEG =
            new SupportedFileType(new String[]{"jpg", "jpeg"}, "image/jpeg");
    public static final SupportedFileType PNG = new SupportedFileType("png", "image/png");
    public static final SupportedFileType WEBP = new SupportedFileType("webp", "image/webp");

    /** The image upload policy: only these declared formats are accepted. */
    public static final FileTypePolicy SUPPORTED = new FileTypePolicy(Set.of(JPEG, PNG, WEBP));

    private ImageInputFormats() {
    }

    /** Validates the declared extension/content-type pairing of an image upload. */
    public static SupportedFileType requireFile(String extension, String contentType) {
        return SUPPORTED.requireFile(extension, contentType);
    }
}
