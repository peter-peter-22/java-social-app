package com.example.media.api.upload;

import com.example.media.api.security.UploadPermissionValidator;
import com.example.media.contract.asset.*;
import com.example.media.contract.object.ObjectLifetime;
import com.example.media.contract.object.ObjectRef;
import com.example.media.contract.port.AssetStore;
import com.example.media.contract.port.ObjectStore;
import com.example.media.contract.upload.UploadId;
import com.example.media.contract.upload.UploadVisibility;
import com.example.media.contract.worker.OriginalFile;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.InputStream;
import java.util.List;

/**
 * Shared validation, permission consumption, and original-object storage for every upload.
 */
@Service
@RequiredArgsConstructor
public class UploadPreparation {
    private final AssetStore assetStore;
    private final ObjectStore objectStore;
    private final UploadPermissionValidator uploadPermissionValidator;
    private final TransactionTemplate transactions;

    /** Pure validation, before transformation resolution or any reservation and storage calls. */
    ValidatedFile validate(StartMediaUpload.Request request, long bytes, @Nullable String contentType) {
        var extension = request.extension();
        if (extension == null || extension.isBlank())
            throw new IllegalArgumentException("the extension of the upload is required");
        if (bytes <= 0)
            throw new IllegalArgumentException("the uploaded file is empty");
        if (request.desiredBytes() != null && request.desiredBytes() != bytes)
            throw new IllegalArgumentException("the file size does not match the expected value");
        var resolvedContentType = contentType == null ? Asset.defaultContentType() : contentType;
        if (request.desiredContentType() != null && !request.desiredContentType().equals(resolvedContentType))
            throw new IllegalArgumentException("the file content type does not match the expected value");
        return new ValidatedFile(extension, bytes, resolvedContentType);
    }

    /**
     * Consumes one use of the presented permission, registers the original finalizing asset, and
     * stores the temporary original object. The returned plan carries the upload id (the
     * permission's, or a fresh one in permission-less mode), the original-file descriptor, and the
     * visibility for the finalize or worker context.
     */
    PreparedUpload prepare(
            StartMediaUpload.Request request,
            ValidatedFile file,
            InputStream content,
            AssetDeliveryProtocol protocol,
            List<String> eagerNames,
            @Nullable String incomingName
    ) {
        var placement = objectStore.homePlacement();
        var originalId = AssetId.generate();
        var entryPoint = "original." + file.extension();
        var permission = uploadPermissionValidator.consume(
                request.permission(),
                new UploadPermissionValidator.Constraints(
                        file.extension(), file.contentType(), file.bytes(), eagerNames, incomingName));
        var uploadId = permission == null ? UploadId.generate() : permission.uploadId();
        var visibility = permission == null ? UploadVisibility.PUBLIC : permission.visibility();
        var webhookEnabled = permission != null && permission.webhookEnabled();
        var originalFile = new OriginalFile(
                protocol, file.contentType(), file.extension(), entryPoint, file.bytes());
        var reservation = transactions.execute(_ -> {
            assetStore.registerAsset(new NewAsset(
                    originalId, placement, protocol, file.contentType(), entryPoint, file.extension(),
                    false, file.bytes(), List.of(entryPoint)));
            return new PreparedUpload(
                    uploadId, originalId, originalFile, placement,
                    placement.prefixOf(originalId).resolve(entryPoint),
                    visibility, webhookEnabled);
        });
        // Remote storage stays outside the transaction; unfinished uploads retain the cleanup policy.
        objectStore.put(reservation.source(), content, file.bytes(), file.contentType(), ObjectLifetime.TEMPORARY);
        return reservation;
    }

    record ValidatedFile(String extension, long bytes, String contentType) {
    }

    record PreparedUpload(
            UploadId uploadId,
            AssetId originalAssetId,
            OriginalFile originalFile,
            AssetPlacement placement,
            ObjectRef source,
            UploadVisibility visibility,
            boolean webhookEnabled
    ) {
    }
}
