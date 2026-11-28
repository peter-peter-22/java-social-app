package com.example.media.contract.worker;

import com.example.media.contract.asset.AssetId;
import com.example.media.contract.asset.ImageMetadata;
import com.example.media.contract.object.ObjectPrefix;

import java.util.List;
import java.util.Objects;

/**
 * One produced result of an image transform.
 * The paths are relative to the output prefix, exactly as they must be registered on the asset.
 * The worker allocates the asset id and prefix on every execution; the API validates them and
 * registers the asset only for the execution it accepts.
 */
public record CompletedImageOutput(
        AssetId assetId,
        ObjectPrefix prefix,
        String entryPoint,
        List<String> objects,
        long bytes,
        String contentType,
        ImageMetadata metadata
) implements CompletedOutput<ImageMetadata> {
    public CompletedImageOutput {
        objects = List.copyOf(objects);
        OutputPaths.requireConsistent(assetId, prefix, entryPoint, objects, bytes);
        Objects.requireNonNull(contentType, "contentType");
        Objects.requireNonNull(metadata, "metadata");
    }
}
