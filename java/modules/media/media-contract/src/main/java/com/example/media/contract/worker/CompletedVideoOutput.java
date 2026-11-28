package com.example.media.contract.worker;

import com.example.media.contract.asset.AssetId;
import com.example.media.contract.asset.VideoMetadata;
import com.example.media.contract.object.ObjectPrefix;

import java.util.List;
import java.util.Objects;

/**
 * One produced result of a video transform.
 * The paths are relative to the output prefix, exactly as they must be registered on the asset.
 * The worker allocates the asset id and prefix on every execution; the API validates them and
 * registers the asset only for the execution it accepts.
 *
 * <p>The entry point of an MP4 result is the file itself; the entry point of an HLS result is the
 * master playlist and the object list covers every playlist and segment of the asset.</p>
 */
public record CompletedVideoOutput(
        AssetId assetId,
        ObjectPrefix prefix,
        String entryPoint,
        List<String> objects,
        long bytes,
        String contentType,
        VideoMetadata metadata
) implements CompletedOutput<VideoMetadata> {
    public CompletedVideoOutput {
        objects = List.copyOf(objects);
        OutputPaths.requireConsistent(assetId, prefix, entryPoint, objects, bytes);
        Objects.requireNonNull(contentType, "contentType");
        Objects.requireNonNull(metadata, "metadata");
    }
}
