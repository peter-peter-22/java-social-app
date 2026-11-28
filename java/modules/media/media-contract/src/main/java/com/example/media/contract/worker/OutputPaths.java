package com.example.media.contract.worker;

import com.example.media.contract.asset.AssetId;
import com.example.media.contract.object.ObjectPrefix;

import java.util.List;
import java.util.Objects;

/**
 * The validation shared by the produced outputs of every media kind. The API registers these paths
 * as asset objects, so an absolute path, a parent segment, or a prefix of another asset is rejected
 * before it can leave the worker.
 */
final class OutputPaths {

    private OutputPaths() {
    }

    /** Checks the identity and object list one produced output reports. */
    static void requireConsistent(
            AssetId assetId,
            ObjectPrefix prefix,
            String entryPoint,
            List<String> objects,
            long bytes
    ) {
        Objects.requireNonNull(assetId, "assetId");
        Objects.requireNonNull(prefix, "prefix");
        if (!prefix.keyPrefix().equals(assetId.value().toString()))
            throw new IllegalArgumentException(
                    "the prefix must be the asset id: " + prefix.keyPrefix() + " != " + assetId.value());
        Objects.requireNonNull(entryPoint, "entryPoint");
        Objects.requireNonNull(objects, "objects");
        if (objects.isEmpty())
            throw new IllegalArgumentException("a produced output must contain at least one object");
        if (!objects.contains(entryPoint))
            throw new IllegalArgumentException("the entrypoint must be one of the produced objects: " + entryPoint);
        for (var object : objects)
            requireRelativeObjectPath(object);
        requireRelativeObjectPath(entryPoint);
        if (bytes < 0) throw new IllegalArgumentException("bytes must not be negative: " + bytes);
    }

    /**
     * The object paths are relative to the asset prefix. Absolute paths or parent segments would
     * escape the asset directory, so they are rejected before the API registers them.
     */
    private static void requireRelativeObjectPath(String path) {
        if (path.isBlank())
            throw new IllegalArgumentException("an object path must not be blank");
        if (path.startsWith("/") || path.contains("\\"))
            throw new IllegalArgumentException("an object path must be a relative path: " + path);
        for (var segment : path.split("/")) {
            if (segment.isEmpty() || segment.equals(".") || segment.equals(".."))
                throw new IllegalArgumentException(
                        "an object path must not contain empty or parent segments: " + path);
        }
    }
}
