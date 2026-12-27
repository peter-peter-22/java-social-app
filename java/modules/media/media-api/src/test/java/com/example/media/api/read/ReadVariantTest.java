package com.example.media.api.read;

import com.example.media.api.security.DownloadDeniedException;
import com.example.media.api.security.DownloadTokenService;
import com.example.media.contract.asset.Asset;
import com.example.media.contract.asset.AssetDeliveryProtocol;
import com.example.media.contract.asset.AssetId;
import com.example.media.contract.asset.AssetPlacement;
import com.example.media.contract.asset.AssetStatus;
import com.example.media.contract.object.ObjectRef;
import com.example.media.contract.port.AssetStore;
import com.example.media.contract.port.ObjectStore;
import com.example.media.contract.port.UploadRegistry;
import com.example.media.contract.transformation.NamedTransformationId;
import com.example.media.contract.transformation.TransformationVersionId;
import com.example.media.contract.upload.Upload;
import com.example.media.contract.upload.UploadId;
import com.example.media.contract.upload.UploadVisibility;
import com.example.media.contract.variant.Variant;
import com.example.media.contract.variant.VariantId;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.ByteArrayInputStream;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ReadVariantTest {

    private final UploadRegistry uploadRegistry = mock();
    private final AssetStore assetStore = mock();
    private final ObjectStore objectStore = mock();
    private final DownloadTokenService downloadTokenService = mock();
    private final ReadVariant useCase =
            new ReadVariant(uploadRegistry, assetStore, objectStore, downloadTokenService);

    private static final UploadId UPLOAD_ID = UploadId.generate();
    private static final AssetId ASSET_ID = AssetId.generate();

    private final Asset asset = new Asset(ASSET_ID, new AssetPlacement("eu-west", "uploads"),
            AssetStatus.READY, AssetDeliveryProtocol.IMAGE, "image/webp", "profile.webp", "webp",
            false, 3, List.of("profile.webp"), null, null, Instant.now());

    private final Upload upload = new Upload(UPLOAD_ID, "eu-west", ASSET_ID,
            UploadVisibility.PUBLIC, Instant.now());

    @Test
    void deliversTheNamedVariant() {
        when(uploadRegistry.findUpload(UPLOAD_ID)).thenReturn(Optional.of(upload));
        when(uploadRegistry.findVariant("eu-west", UPLOAD_ID, "profile")).thenReturn(Optional.of(new Variant(
                new VariantId(new UploadId(UUID.randomUUID()), new NamedTransformationId(UUID.randomUUID())),
                new TransformationVersionId(UUID.randomUUID()),
                ASSET_ID,
                Instant.now())));
        when(assetStore.findAsset("eu-west", ASSET_ID)).thenReturn(Optional.of(asset));
        var content = new ByteArrayInputStream(new byte[3]);
        when(objectStore.get(any())).thenReturn(content);

        var file = useCase.read(UPLOAD_ID, "profile", null, null);

        assertThat(file.contentType()).isEqualTo("image/webp");
        assertThat(file.fileName()).isEqualTo("profile.webp");
        assertThat(file.content()).isSameAs(content);
        assertThat(file.visibility()).isEqualTo(UploadVisibility.PUBLIC);
        verify(objectStore).get(new ObjectRef("eu-west", "uploads", ASSET_ID.value() + "/profile_webp"));
    }

    @ParameterizedTest
    @CsvSource({
            "master.m3u8, application/vnd.apple.mpegurl, master.m3u8",
            "var-1080p/index.m3u8, application/vnd.apple.mpegurl, index.m3u8",
            "var-1080p/init_0.mp4, video/mp4, init_0.mp4",
            "var-1080p/segment-0.m4s, video/iso.segment, segment-0.m4s",
            "var-1080p/unknown.bin, application/octet-stream, unknown.bin"
    })
    void deliversAnObjectOfTheVariantByItsRelativePath(String path, String contentType, String fileName) {
        var hlsAsset = new Asset(ASSET_ID, new AssetPlacement("eu-west", "uploads"),
                AssetStatus.READY, AssetDeliveryProtocol.HLS_CMAF, "application/vnd.apple.mpegurl",
                "master.m3u8", "m3u8", true, 9,
                List.of("master.m3u8", "var-1080p/index.m3u8", "var-1080p/segment-0.m4s",
                        "var-1080p/init_0.mp4", "var-1080p/unknown.bin"),
                null, null, Instant.now());
        when(uploadRegistry.findUpload(UPLOAD_ID)).thenReturn(Optional.of(upload));
        when(uploadRegistry.findVariant("eu-west", UPLOAD_ID, "hls")).thenReturn(Optional.of(new Variant(
                new VariantId(new UploadId(UUID.randomUUID()), new NamedTransformationId(UUID.randomUUID())),
                new TransformationVersionId(UUID.randomUUID()),
                ASSET_ID,
                Instant.now())));
        when(assetStore.findAsset("eu-west", ASSET_ID)).thenReturn(Optional.of(hlsAsset));
        var content = new ByteArrayInputStream(new byte[3]);
        when(objectStore.get(any())).thenReturn(content);

        var file = useCase.readFile(UPLOAD_ID, "hls", null, path, null);

        assertThat(file.contentType()).isEqualTo(contentType);
        assertThat(file.fileName()).isEqualTo(fileName);
        assertThat(file.content()).isSameAs(content);
        assertThat(file.visibility()).isEqualTo(UploadVisibility.PUBLIC);
        verify(objectStore).get(hlsAsset.prefix().resolve(path));
    }

    @Test
    void anObjectThatTheVariantDidNotRegisterIsNotFound() {
        when(uploadRegistry.findUpload(UPLOAD_ID)).thenReturn(Optional.of(upload));
        when(uploadRegistry.findVariant("eu-west", UPLOAD_ID, "profile")).thenReturn(Optional.of(new Variant(
                new VariantId(new UploadId(UUID.randomUUID()), new NamedTransformationId(UUID.randomUUID())),
                new TransformationVersionId(UUID.randomUUID()),
                ASSET_ID,
                Instant.now())));
        when(assetStore.findAsset("eu-west", ASSET_ID)).thenReturn(Optional.of(asset));

        assertThatThrownBy(() -> useCase.readFile(UPLOAD_ID, "profile", null, "missing.webp", null))
                .isInstanceOf(VariantNotFoundException.class);
        verifyNoInteractions(objectStore);
    }

    @Test
    void missingVariantIsNotFound() {
        when(uploadRegistry.findUpload(UPLOAD_ID)).thenReturn(Optional.of(upload));
        when(uploadRegistry.findVariant("eu-west", UPLOAD_ID, "profile1")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> useCase.read(UPLOAD_ID, "profile1", null, null))
                .isInstanceOf(VariantNotFoundException.class);
    }

    @Test
    void aDeniedReadPropagates() {
        when(uploadRegistry.findUpload(UPLOAD_ID)).thenReturn(Optional.of(
                new Upload(upload.id(), upload.region(), ASSET_ID, UploadVisibility.PRIVATE, upload.createdAt())));
        when(uploadRegistry.findVariant("eu-west", UPLOAD_ID, "profile")).thenReturn(Optional.of(new Variant(
                new VariantId(upload.id(), new NamedTransformationId(UUID.randomUUID())),
                new TransformationVersionId(UUID.randomUUID()),
                ASSET_ID,
                Instant.now())));
        when(assetStore.findAsset("eu-west", ASSET_ID)).thenReturn(Optional.of(asset));
        doThrow(new DownloadDeniedException("denied"))
                .when(downloadTokenService).authorizeVariant(any(), any(), any(), any());

        assertThatThrownBy(() -> useCase.read(UPLOAD_ID, "profile", "123", null))
                .isInstanceOf(DownloadDeniedException.class);
    }
}
