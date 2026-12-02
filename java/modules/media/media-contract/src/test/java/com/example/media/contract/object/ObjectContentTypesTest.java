package com.example.media.contract.object;

import com.example.media.contract.asset.Asset;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class ObjectContentTypesTest {
    @ParameterizedTest
    @CsvSource({
            "default.jpg, image/jpeg",
            "default.JPEG, image/jpeg",
            "default.webp, image/webp",
            "master.m3u8, application/vnd.apple.mpegurl",
            "var-high/index.M3U8, application/vnd.apple.mpegurl",
            "result.mp4, video/mp4",
            "var-high/init_0.mp4, video/mp4",
            "var-high/segment-0.m4s, video/iso.segment"
    })
    void identifiesGeneratedObjects(String path, String contentType) {
        assertThat(Asset.contentTypeForPath(path)).isEqualTo(contentType);
    }

    @ParameterizedTest
    @ValueSource(strings = {"unknown.bin", "no-extension", "trailing.", "dir.mp4/file", "dir.m3u8/file.unknown"})
    void unknownObjectsAreBinary(String path) {
        assertThat(Asset.contentTypeForPath(path)).isEqualTo("application/octet-stream");
    }
}