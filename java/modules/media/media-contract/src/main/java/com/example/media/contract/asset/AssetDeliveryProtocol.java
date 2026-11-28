package com.example.media.contract.asset;

import com.example.media.contract.transformation.ImageTransformationSpec;
import com.example.media.contract.transformation.TransformationSpec;
import com.example.media.contract.transformation.VideoEncoding;
import com.example.media.contract.transformation.VideoTransformationSpec;

import java.util.Objects;

/**
 * The delivery protocol tells the client how to access and handle an asset.
 * E.g., an image and a video require different display elements in the browser.
 * The names are the values stored in the registry's delivery_protocol column; do not rename them.
 */
public enum AssetDeliveryProtocol {
    IMAGE,
    VIDEO,
    HLS_CMAF,
    RAW;

    /**
     * The protocol of a result produced by one transformation. The encoding decides: an image is
     * {@link #IMAGE}, an MP4 video is {@link #VIDEO}, and an HLS playlist is {@link #HLS_CMAF} (the
     * client needs the playlist and its segments, not a single file).
     */
    public static AssetDeliveryProtocol of(TransformationSpec spec) {
        Objects.requireNonNull(spec, "spec");
        return switch (spec) {
            case ImageTransformationSpec ignored -> IMAGE;
            case VideoTransformationSpec video -> switch (video.encoding()) {
                case VideoEncoding.Mp4 ignored -> VIDEO;
                case VideoEncoding.Hls ignored -> HLS_CMAF;
            };
        };
    }
}
