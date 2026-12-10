package com.example.media.api.read;

import com.example.media.api.upload.UploadNotFoundException;
import com.example.media.contract.asset.AssetDeliveryProtocol;
import com.example.media.contract.asset.ImageMetadata;
import com.example.media.contract.manifest.ManifestAsset;
import com.example.media.contract.manifest.ManifestOriginal;
import com.example.media.contract.manifest.UploadManifest;
import com.example.media.contract.port.UploadRegistry;
import com.example.media.contract.upload.UploadKey;
import com.example.media.contract.upload.UploadVisibility;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ReadUploadManifestTest {
    private static final UploadKey KEY = new UploadKey("cover");

    private final UploadRegistry registry = mock(UploadRegistry.class);
    private final ReadUploadManifest read = new ReadUploadManifest(registry);

    @Test
    void returnsTheFinalizedManifest() {
        var manifest = new UploadManifest(
                KEY.value(),
                "11111111-1111-1111-1111-111111111111",
                UploadVisibility.PUBLIC,
                new ManifestOriginal(
                        new ManifestAsset(
                                "1790000000123",
                                AssetDeliveryProtocol.IMAGE,
                                "image/webp",
                                "webp",
                                new ImageMetadata(1200, 800),
                                null),
                        null,
                        null),
                List.of());
        when(registry.findManifest(KEY)).thenReturn(Optional.of(manifest));

        assertThat(read.read(KEY)).isSameAs(manifest);
    }

    @Test
    void aMissingOrIncompleteUploadIsNotFound() {
        when(registry.findManifest(KEY)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> read.read(KEY)).isInstanceOf(UploadNotFoundException.class);
    }
}
