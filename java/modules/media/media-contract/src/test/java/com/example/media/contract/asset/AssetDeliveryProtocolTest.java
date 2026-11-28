package com.example.media.contract.asset;

import com.example.media.contract.transformation.ImageEncoding;
import com.example.media.contract.transformation.ImageTransformationSpec;
import com.example.media.contract.transformation.VideoEncoding;
import com.example.media.contract.transformation.VideoTransformationSpec;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The delivery protocol of a registered asset follows the encoding of the transformation that
 * produced it: an image is {@link AssetDeliveryProtocol#IMAGE}, an MP4 video is
 * {@link AssetDeliveryProtocol#VIDEO}, and an HLS playlist is {@link AssetDeliveryProtocol#HLS_CMAF}.
 */
class AssetDeliveryProtocolTest {

    @Test
    void anImageTransformationProducesAnImageAsset() {
        var spec = new ImageTransformationSpec(null, null, null, new ImageEncoding.Webp(50));

        assertThat(AssetDeliveryProtocol.of(spec)).isEqualTo(AssetDeliveryProtocol.IMAGE);
    }

    @Test
    void anMp4TransformationProducesAVideoAsset() {
        var spec = new VideoTransformationSpec(VideoEncoding.Mp4.builder()
                .video(VideoEncoding.VideoSettings.h264())
                .audio(VideoEncoding.AudioSettings.aac())
                .build());

        assertThat(AssetDeliveryProtocol.of(spec)).isEqualTo(AssetDeliveryProtocol.VIDEO);
    }

    @Test
    void anHlsTransformationProducesAnHlsAsset() {
        var spec = new VideoTransformationSpec(VideoEncoding.Hls.builder()
                .video(VideoEncoding.VideoSettings.h264())
                .audio(VideoEncoding.AudioSettings.aac())
                .segmentSeconds(2)
                .tracks(List.of(VideoEncoding.Hls.HlsTrack.builder()
                        .name("single")
                        .videoBitrate(800_000)
                        .build()))
                .build());

        assertThat(AssetDeliveryProtocol.of(spec)).isEqualTo(AssetDeliveryProtocol.HLS_CMAF);
    }

    @Test
    void aMissingSpecIsRejected() {
        assertThatThrownBy(() -> AssetDeliveryProtocol.of(null))
                .isInstanceOf(NullPointerException.class);
    }
}
