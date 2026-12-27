package com.example.media.api.upload;

import org.junit.jupiter.api.Test;
import org.springframework.util.unit.DataSize;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The intake configuration keeps the file cap inside the request cap and rejects negative sizes. */
class UploadIntakePropertiesTest {

    @Test
    void acceptsTheProductionDefaults() {
        var properties = new UploadIntakeProperties(
                DataSize.ofMegabytes(250), DataSize.ofMegabytes(260), DataSize.ofMegabytes(1));

        assertThat(properties.maxFileSize()).isEqualTo(DataSize.ofMegabytes(250));
        assertThat(properties.maxRequestSize()).isEqualTo(DataSize.ofMegabytes(260));
        assertThat(properties.fileSizeThreshold()).isEqualTo(DataSize.ofMegabytes(1));
    }

    @Test
    void rejectsANonPositiveFileLimit() {
        assertThatThrownBy(() -> new UploadIntakeProperties(
                DataSize.ofBytes(0), DataSize.ofMegabytes(260), DataSize.ofMegabytes(1)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("max-file-size must be positive");
    }

    @Test
    void rejectsARequestLimitBelowTheFileLimit() {
        assertThatThrownBy(() -> new UploadIntakeProperties(
                DataSize.ofMegabytes(250), DataSize.ofMegabytes(249), DataSize.ofMegabytes(1)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("max-request-size must be at least max-file-size");
    }

    @Test
    void rejectsANegativeSpoolThreshold() {
        assertThatThrownBy(() -> new UploadIntakeProperties(
                DataSize.ofMegabytes(250), DataSize.ofMegabytes(260), DataSize.ofBytes(-1)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("file-size-threshold must not be negative");
    }
}
