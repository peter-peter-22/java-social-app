package com.example.social.contract.media;

/**
 * The metadata needed to reserve a displaying element before the media loads. The kind is the
 * JSON discriminator; the concrete image and video records carry their own dimensions and
 * duration.
 */
public sealed interface MediaMetadata permits ImageMetadata, VideoMetadata {
    Kind kind();

    enum Kind {
        IMAGE,
        VIDEO
    }
}
