package com.example.social.api.media;

import com.example.media.client.MediaAdminClient;
import com.example.media.contract.asset.AssetDeliveryProtocol;
import com.example.media.contract.asset.ImageMetadata;
import com.example.media.contract.asset.VideoMetadata;
import com.example.media.contract.manifest.ManifestAsset;
import com.example.media.contract.manifest.ManifestOriginal;
import com.example.media.contract.manifest.UploadManifest;
import com.example.media.contract.upload.UploadVisibility;
import com.example.social.contract.media.DisplayFormat;
import com.example.social.contract.media.UploadKey;
import com.example.social.contract.media.UploadPurpose;
import com.example.social.contract.media.UploadReceipt;
import com.example.social.contract.media.UploadReceiptStatus;
import com.example.social.contract.port.MediaAttachmentRegistry;
import com.example.social.contract.port.UploadReceiptRegistry;
import com.example.social.contract.user.UserId;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MediaConfirmationTest {
    private static final UUID USER_ID = UUID.randomUUID();
    private static final UUID RECEIPT_ID = UUID.randomUUID();
    private static final UUID PERMISSION_ID = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-12-10T12:00:00Z");
    private static final UploadKey KEY = new UploadKey("upload_1");

    private final UploadReceiptRegistry receipts = mock(UploadReceiptRegistry.class);
    private final MediaAttachmentRegistry attachments = mock(MediaAttachmentRegistry.class);
    private final MediaAdminClient media = mock(MediaAdminClient.class);
    private final MediaConfirmation confirmation = new MediaConfirmation(
            receipts, attachments, media, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void mapsAnImageManifestToTheSameDisplayDtoUsedEverywhere() {
        givenReceipt(UploadPurpose.POST_IMAGE, "image/jpeg");
        when(media.readUploadManifest(KEY.value())).thenReturn(manifest(
                new ManifestAsset(
                        "1790000000123", AssetDeliveryProtocol.IMAGE, "image/webp", "webp",
                        new ImageMetadata(1200, 800), null)));

        var prepared = confirmation.prepare(
                new UserId(USER_ID), List.of(RECEIPT_ID), Set.of(UploadPurpose.POST_IMAGE));

        assertThat(prepared).singleElement().satisfies(item -> {
            assertThat(item.attachment().uploadKey()).isEqualTo(KEY);
            assertThat(item.attachment().displayFormat()).isEqualTo(DisplayFormat.IMAGE);
            assertThat(item.attachment().original().metadata()).isInstanceOf(
                    com.example.social.contract.media.ImageMetadata.class);
            assertThat(item.attachment().originalTransformation().name())
                    .isEqualTo("post-image-original");
        });
    }

    @Test
    void anOriginalGifUploadKeepsVideoDeliveryButGetsGifPresentation() {
        givenReceipt(UploadPurpose.POST_VIDEO, "image/gif");
        when(media.readUploadManifest(KEY.value())).thenReturn(manifest(
                new ManifestAsset(
                        "1790000000123", AssetDeliveryProtocol.VIDEO, "video/mp4", "mp4",
                        null, new VideoMetadata(640, 360, 4200))));

        var prepared = confirmation.prepare(
                new UserId(USER_ID), List.of(RECEIPT_ID), Set.of(UploadPurpose.POST_VIDEO));

        assertThat(prepared.getFirst().attachment().displayFormat()).isEqualTo(DisplayFormat.GIF);
        assertThat(prepared.getFirst().attachment().original().deliveryProtocol())
                .isEqualTo(com.example.social.contract.media.MediaDeliveryProtocol.VIDEO);
    }

    @Test
    void rejectsAReceiptOwnedBySomeoneElse() {
        givenReceipt(UploadPurpose.POST_IMAGE, "image/jpeg");

        assertThatThrownBy(() -> confirmation.prepare(
                new UserId(UUID.randomUUID()), List.of(RECEIPT_ID), Set.of(UploadPurpose.POST_IMAGE)))
                .isInstanceOf(MediaReceiptNotFoundException.class);
    }

    @Test
    void rejectsAManifestFromAnotherPermission() {
        givenReceipt(UploadPurpose.POST_IMAGE, "image/jpeg");
        var manifest = manifest(new ManifestAsset(
                "1", AssetDeliveryProtocol.IMAGE, "image/webp", "webp",
                new ImageMetadata(10, 10), null));
        when(media.readUploadManifest(KEY.value())).thenReturn(new UploadManifest(
                manifest.uploadKey(), UUID.randomUUID().toString(), manifest.visibility(),
                manifest.original(), manifest.variants()));

        assertThatThrownBy(() -> confirmation.prepare(
                new UserId(USER_ID), List.of(RECEIPT_ID), Set.of(UploadPurpose.POST_IMAGE)))
                .isInstanceOf(MediaAttachmentRejectedException.class);
    }

    private void givenReceipt(UploadPurpose purpose, String contentType) {
        when(receipts.findById(RECEIPT_ID)).thenReturn(Optional.of(new UploadReceipt(
                RECEIPT_ID,
                new UserId(USER_ID),
                purpose,
                PERMISSION_ID,
                KEY,
                contentType,
                "jpg",
                UploadReceiptStatus.ISSUED,
                NOW.plusSeconds(900),
                NOW,
                null)));
    }

    private static UploadManifest manifest(ManifestAsset asset) {
        return new UploadManifest(
                KEY.value(),
                PERMISSION_ID.toString(),
                UploadVisibility.PUBLIC,
                new ManifestOriginal(
                        asset,
                        "post-image-original",
                        "11111111-1111-1111-1111-111111111111"),
                List.of());
    }
}
