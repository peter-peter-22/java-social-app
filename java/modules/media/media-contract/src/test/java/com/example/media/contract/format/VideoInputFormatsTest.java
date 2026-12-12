package com.example.media.contract.format;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The shared video input catalog used by uploads, social permissions, and the worker. */
class VideoInputFormatsTest {

    @Test
    void matchesSupportedFilesCaseInsensitivelyAndNormalizesTheExtension() {
        assertThat(VideoInputFormats.requireFile(".MOV", "VIDEO/QUICKTIME"))
                .isEqualTo(VideoInputFormats.MOV);
        assertThat(VideoInputFormats.requireFile("mp4", "video/mp4"))
                .isEqualTo(VideoInputFormats.MP4);
        assertThat(VideoInputFormats.requireFile("webm", "video/webm"))
                .isEqualTo(VideoInputFormats.WEBM);
        assertThat(VideoInputFormats.requireFile("gif", "image/gif"))
                .isEqualTo(VideoInputFormats.GIF);
    }

    @Test
    void rejectsAnUnsupportedFormat() {
        assertThatThrownBy(() -> VideoInputFormats.requireFile("avi", "video/x-msvideo"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("avi")
                .hasMessageContaining("video/x-msvideo");
    }

    @Test
    void rejectsAnExtensionThatDoesNotMatchTheContentType() {
        assertThatThrownBy(() -> VideoInputFormats.requireFile("mov", "video/mp4"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
