package com.example.media.contract.manifest;

import com.example.media.contract.asset.AssetDeliveryProtocol;
import com.example.media.contract.asset.ImageMetadata;
import com.example.media.contract.asset.VideoMetadata;
import org.jspecify.annotations.Nullable;

import java.util.Objects;

/**
 * The displayable facts about one finalized asset: the values a client needs to build its versioned
 * read URL and size the displaying element. Storage placement, object paths, and asset ids stay in
 * the media service.
 *
 * <p>Exactly one metadata record is present: image metadata for an image asset, video metadata for
 * a video or HLS asset. The manifest reader rejects a ready asset that has neither or both.</p>
 */
public record ManifestAsset(
        String version,
        AssetDeliveryProtocol deliveryProtocol,
        String contentType,
        @Nullable String extension,
        @Nullable ImageMetadata image,
        @Nullable VideoMetadata video
) {
    public ManifestAsset {
        Objects.requireNonNull(version, "version");
        Objects.requireNonNull(deliveryProtocol, "deliveryProtocol");
        Objects.requireNonNull(contentType, "contentType");
        if ((image == null) == (video == null))
            throw new IllegalArgumentException("an asset manifest needs exactly one metadata kind");
    }
}
