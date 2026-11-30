package com.example.media.api.read;

import com.example.media.contract.asset.Asset;
import com.example.media.contract.object.ObjectContentTypes;
import com.example.media.contract.port.ObjectStore;
import com.example.media.contract.upload.UploadVisibility;

import java.io.InputStream;
import java.util.Objects;

/**
 * The stored file a read use case returns for delivery: the content type to answer with, the file
 * name to suggest, the content stream, and the upload's visibility so the controller can choose the
 * cache header. The controller maps it to HTTP.
 *
 * <p>An asset can hold more than one object: an HLS variant is a master playlist, one playlist per
 * track, and the segments. The asset records the content type of its entry point only. Other
 * objects use the same path-based content-type policy as the worker's uploads, including for
 * existing objects whose storage metadata predates that policy.</p>
 */
public record StoredFile(String contentType, String fileName, InputStream content, UploadVisibility visibility) {
    public StoredFile {
        Objects.requireNonNull(contentType, "contentType");
        Objects.requireNonNull(fileName, "fileName");
        Objects.requireNonNull(content, "content");
        Objects.requireNonNull(visibility, "visibility");
    }

    /** Opens the entry file of a stored asset for delivery. */
    static StoredFile open(Asset asset, ObjectStore objectStore, UploadVisibility visibility) {
        return open(asset, asset.entryPoint(), objectStore, visibility);
    }

    /**
     * Opens one registered object of a stored asset by its path relative to the asset's prefix.
     * A path the asset did not register is a {@link VariantNotFoundException} (404): the read never
     * probes the prefix for an object the asset does not own.
     */
    static StoredFile open(
            Asset asset,
            String relativePath,
            ObjectStore objectStore,
            UploadVisibility visibility
    ) {
        Objects.requireNonNull(relativePath, "relativePath");
        if (!asset.objects().contains(relativePath))
            throw new VariantNotFoundException(
                    "the asset " + asset.id().value() + " has no object at " + relativePath);
        return new StoredFile(
                relativePath.equals(asset.entryPoint())
                        ? asset.contentType() : ObjectContentTypes.forPath(relativePath),
                fileNameOf(relativePath),
                objectStore.get(asset.prefix().resolve(relativePath)),
                visibility);
    }

    /** The file name to suggest: the last segment of the relative path. */
    private static String fileNameOf(String relativePath) {
        return relativePath.substring(relativePath.lastIndexOf('/') + 1);
    }
}