package com.example.media.contract.asset;

import com.example.media.contract.object.ObjectPrefix;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * A registered asset: an immutable set of objects under one prefix.
 * Registered assets are immutable; new content means a new asset with a new id.
 * The content type describes the entry point only, not every object in the asset.
 */
public record Asset(
        AssetId id,
        AssetPlacement placement,
        AssetStatus status,
        AssetDeliveryProtocol deliveryProtocol,
        String contentType,
        String entryPoint,
        @Nullable String extension,
        boolean directory,
        long bytes,
        List<String> objects,
        @Nullable ImageMetadata image,
        @Nullable VideoMetadata video,
        Instant createdAt
) {
    public Asset {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(placement, "placement");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(deliveryProtocol, "deliveryProtocol");
        Objects.requireNonNull(contentType, "contentType");
        if (contentType.length() > 127)
            throw new IllegalArgumentException("contentType is longer than 127 characters");
        Objects.requireNonNull(entryPoint, "entryPoint");
        if (entryPoint.length() > 255)
            throw new IllegalArgumentException("entryPoint is longer than 255 characters");
        if (bytes < 0) throw new IllegalArgumentException("bytes must not be negative: " + bytes);
        Objects.requireNonNull(objects, "objects");
        objects = List.copyOf(objects);
        if (objects.isEmpty())
            throw new IllegalArgumentException("an asset must register at least one object");
        for (String relativePath : objects) {
            Objects.requireNonNull(relativePath, "objects element");
            if (relativePath.length() > 255)
                throw new IllegalArgumentException("object path is longer than 255 characters: " + relativePath);
        }
        if (!objects.contains(entryPoint))
            throw new IllegalArgumentException("the entrypoint must be one of the registered objects: " + entryPoint);
        Objects.requireNonNull(createdAt, "createdAt");
    }

    /**
     * The prefix that owns every object of this asset.
     * The asset id is the prefix, so keys of different assets cannot collide.
     */
    public ObjectPrefix prefix() {
        return placement.prefixOf(id);
    }

    /**
     * The read cache version of this asset: its creation instant as decimal epoch milliseconds.
     * A replaced file is a new asset with a new {@code createdAt}, so its version changes and old
     * read URLs and download tokens stop matching. The version is part of a download token's
     * signature, so a token minted for one file version cannot read another.
     */
    public String version() {
        return Long.toString(createdAt.toEpochMilli());
    }

    /**
     * The content type policy for generated object names, applied before object-key escaping.
     * The encoding owns the entry-point type; this policy identifies the other files of an
     * output without depending on the host's MIME database. Unknown extensions are binary, never
     * implicitly the same type as the asset's entry point.
     *
     * <p>Supported today because the workers produce them: JPEG and WebP images, MP4 files, HLS
     * playlists ({@code .m3u8}), and fMP4 init/segment files ({@code .mp4}/{@code .m4s}). The video
     * worker muxes HLS as fMP4 only (see {@code FfmpegCommandBuilder}: {@code -hls_segment_type
     * fmp4}, init {@code init_0.mp4}, segments {@code segment-%d.m4s}), so MPEG-TS
     * ({@code .ts}) is intentionally absent: adding it means the worker can emit it.
     * Add mappings when adding output formats.</p>
     */
    public static String contentTypeForPath(String relativePath) {
        Objects.requireNonNull(relativePath, "relativePath");
        var dot = relativePath.lastIndexOf('.');
        if (dot <= relativePath.lastIndexOf('/'))
            return defaultContentType();
        return switch (relativePath.substring(dot + 1).toLowerCase(Locale.ROOT)) {
            case "jpg", "jpeg" -> "image/jpeg";
            case "webp" -> "image/webp";
            case "m3u8" -> "application/vnd.apple.mpegurl";
            case "mp4" -> "video/mp4";
            case "m4s" -> "video/iso.segment";
            default -> defaultContentType();
        };
    }

    /**
     * The default mime type for files where we cannot determinate it.
     */
    public static String defaultContentType() {
        return "application/octet-stream";
    }
}