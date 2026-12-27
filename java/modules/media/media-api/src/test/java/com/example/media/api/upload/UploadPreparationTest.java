package com.example.media.api.upload;

import com.example.media.api.security.UploadPermissionValidator;
import com.example.media.contract.port.ObjectStore;
import org.junit.jupiter.api.Test;
import org.springframework.util.unit.DataSize;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/** The shared upload validation uses the parsed actual size, never a declared size, as authority. */
class UploadPreparationTest {
    private final UploadPreparation preparation = new UploadPreparation(
            mock(ObjectStore.class), mock(UploadPermissionValidator.class),
            new UploadIntakeProperties(
                    DataSize.ofBytes(8), DataSize.ofBytes(16), DataSize.ofBytes(4)));

    @Test
    void rejectsAnActualSizeAboveTheIntakeLimit() {
        assertThatThrownBy(() -> preparation.validate(
                new StartMediaUpload.Request(null, "jpg", null, null, null, null, null),
                9, "image/jpeg"))
                .isInstanceOf(UploadTooLargeException.class)
                .hasMessageContaining("larger than the intake limit");
    }

    @Test
    void rejectsADeclaredSizeThatDoesNotMatchTheActualSize() {
        assertThatThrownBy(() -> preparation.validate(
                new StartMediaUpload.Request(null, "jpg", null, 8L, null, null, null),
                7, "image/jpeg"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("does not match the expected value");
    }

    @Test
    void rejectsADeclaredContentTypeThatDoesNotMatchTheActualContentType() {
        assertThatThrownBy(() -> preparation.validate(
                new StartMediaUpload.Request(null, "jpg", "image/png", null, null, null, null),
                3, "image/jpeg"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("does not match the expected value");
    }

    @Test
    void defaultsAMissingContentTypeToOctetStream() {
        var file = preparation.validate(
                new StartMediaUpload.Request(null, "opaque", "application/octet-stream", 3L,
                        null, null, null),
                3, null);

        assertThat(file.contentType()).isEqualTo("application/octet-stream");
        assertThat(file.bytes()).isEqualTo(3);
    }
}
