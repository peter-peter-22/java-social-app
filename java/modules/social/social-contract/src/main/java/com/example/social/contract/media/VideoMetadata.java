package com.example.social.contract.media;

/** The dimensions and duration of a displayable video or animated-GIF conversion. */
public record VideoMetadata(int width, int height, long durationMs) implements MediaMetadata {
    public VideoMetadata {
        if (width <= 0) throw new IllegalArgumentException("width must be positive: " + width);
        if (height <= 0) throw new IllegalArgumentException("height must be positive: " + height);
        if (durationMs <= 0) throw new IllegalArgumentException("durationMs must be positive: " + durationMs);
    }

    @Override
    public Kind kind() {
        return Kind.VIDEO;
    }
}
