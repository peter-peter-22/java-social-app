package com.example.social.contract.media;

/** The dimensions of a displayable image. */
public record ImageMetadata(int width, int height) implements MediaMetadata {
    public ImageMetadata {
        if (width <= 0) throw new IllegalArgumentException("width must be positive: " + width);
        if (height <= 0) throw new IllegalArgumentException("height must be positive: " + height);
    }

    @Override
    public Kind kind() {
        return Kind.IMAGE;
    }
}
