package com.example.social.contract.media;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MediaAttachmentTest {

    @Test
    void anAttachmentKeepsItsOriginalAndHistoricalVariants() {
        var attachment = new MediaAttachment(
                UUID.fromString("11111111-1111-1111-1111-111111111111"),
                DisplayFormat.IMAGE,
                new MediaAsset(
                        "1790000000123",
                        MediaDeliveryProtocol.IMAGE,
                        "image/webp",
                        "webp",
                        new ImageMetadata(1200, 800)),
                new TransformationReference(
                        "post-image-original", "11111111-1111-1111-1111-111111111111"),
                List.of(new MediaVariant(
                        "post-image-thumb",
                        "22222222-2222-2222-2222-222222222222",
                        new MediaAsset(
                                "1790000000124",
                                MediaDeliveryProtocol.IMAGE,
                                "image/webp",
                                "webp",
                                new ImageMetadata(320, 240)))));

        assertThat(attachment.variants()).singleElement()
                .satisfies(variant -> assertThat(variant.transformationVersionId())
                        .isEqualTo("22222222-2222-2222-2222-222222222222"));
    }

    @Test
    void gifUsesVideoDeliveryButTheGifDisplayFormat() {
        var attachment = new MediaAttachment(
                UUID.fromString("22222222-2222-2222-2222-222222222222"),
                DisplayFormat.GIF,
                new MediaAsset(
                        "1790000000123",
                        MediaDeliveryProtocol.VIDEO,
                        "video/mp4",
                        "mp4",
                        new VideoMetadata(640, 360, 4200)),
                null,
                List.of());

        assertThat(attachment.displayFormat()).isEqualTo(DisplayFormat.GIF);
        assertThat(attachment.original().deliveryProtocol()).isEqualTo(MediaDeliveryProtocol.VIDEO);
    }

    @Test
    void rejectsMetadataThatDoesNotMatchTheProtocol() {
        assertThatThrownBy(() -> new MediaAsset(
                "1", MediaDeliveryProtocol.IMAGE, "video/mp4", "mp4",
                new VideoMetadata(640, 360, 1000)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsDuplicateVariantNames() {
        var asset = new MediaAsset(
                "1", MediaDeliveryProtocol.IMAGE, "image/webp", "webp", new ImageMetadata(10, 10));
        var variant = new MediaVariant("thumb", "v1", asset);

        assertThatThrownBy(() -> new MediaAttachment(
                UUID.fromString("33333333-3333-3333-3333-333333333333"), DisplayFormat.IMAGE, asset, null, List.of(variant, variant)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
