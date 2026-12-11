package com.example.media.contract.format;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The shared image input catalog used by uploads, social permissions, and the worker. */
class FileTypePolicyTest {

    @Test
    void matchesSupportedFilesCaseInsensitivelyAndNormalizesTheExtension() {
        var jpeg = ImageInputFormats.requireFile(".JPEG", "IMAGE/JPEG");

        assertThat(jpeg).isEqualTo(ImageInputFormats.JPEG);
        assertThat(jpeg.extensions()).containsExactly("jpg", "jpeg");
        assertThat(jpeg.contentType()).isEqualTo("image/jpeg");
        assertThat(ImageInputFormats.requireFile("jpg", "image/jpeg"))
                .isEqualTo(ImageInputFormats.JPEG);
    }

    @Test
    void rejectsAnUnsupportedFormat() {
        assertThatThrownBy(() -> ImageInputFormats.requireFile("tiff", "image/tiff"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("tiff")
                .hasMessageContaining("image/tiff");
    }

    @Test
    void rejectsAnExtensionThatDoesNotMatchTheContentType() {
        assertThatThrownBy(() -> ImageInputFormats.requireFile("png", "image/jpeg"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
