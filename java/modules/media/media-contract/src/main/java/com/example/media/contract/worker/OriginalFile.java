package com.example.media.contract.worker;

import com.example.media.contract.asset.AssetDeliveryProtocol;

import java.util.Objects;

/**
 * The descriptor of the uploaded original file, carried in the job context.
 *
 * <p>It carries every fact the finalize needs to register the original asset (when the original
 * is kept as the main asset) without having registered a database row before the finalization.
 * The entry point is the file name inside the asset's prefix; an original asset holds exactly that
 * one object.</p>
 */
public record OriginalFile(
        AssetDeliveryProtocol deliveryProtocol,
        String contentType,
        String extension,
        String entryPoint,
        long bytes
) {
    public OriginalFile {
        Objects.requireNonNull(deliveryProtocol, "deliveryProtocol");
        Objects.requireNonNull(contentType, "contentType");
        Objects.requireNonNull(extension, "extension");
        if (extension.isBlank())
            throw new IllegalArgumentException("the extension must not be blank");
        Objects.requireNonNull(entryPoint, "entryPoint");
        if (entryPoint.isBlank())
            throw new IllegalArgumentException("the entry point must not be blank");
        if (bytes <= 0)
            throw new IllegalArgumentException("bytes must be positive: " + bytes);
    }
}