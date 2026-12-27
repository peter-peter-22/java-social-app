package com.example.media.api.upload;

import com.example.media.api.security.UploadPermissionValidator;
import com.example.media.contract.asset.*;
import com.example.media.contract.object.ObjectAlreadyExistsException;
import com.example.media.contract.object.ObjectRef;
import com.example.media.contract.port.ObjectStore;
import com.example.media.contract.upload.UploadId;
import com.example.media.contract.upload.UploadVisibility;
import com.example.media.contract.worker.OriginalFile;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

import java.io.InputStream;
import java.util.List;

/**
 * Shared validation, permission consumption, and original-object staging for every upload.
 *
 * <p>No registry row is written before finalization: the upload only reserves a fresh original
 * asset id and writes the original file to the staging placement. The original-file descriptor is
 * carried in the job context so the finalize can register the kept original from the descriptor.</p>
 */
@Service
@RequiredArgsConstructor
public class UploadPreparation {
    /** How many fresh original asset ids one preparation tries when the staging key exists. */
    private static final int MAX_STAGING_COLLISION_ATTEMPTS = 3;

    private final ObjectStore objectStore;
    private final UploadPermissionValidator uploadPermissionValidator;
    private final UploadIntakeProperties uploadIntakeProperties;

    /** Pure validation, before transformation resolution or any reservation and storage calls. */
    ValidatedFile validate(StartMediaUpload.Request request, long bytes, @Nullable String contentType) {
        var extension = request.extension();
        if (extension == null || extension.isBlank())
            throw new IllegalArgumentException("the extension of the upload is required");
        if (bytes <= 0)
            throw new IllegalArgumentException("the uploaded file is empty");
        if (bytes > uploadIntakeProperties.maxFileSize().toBytes())
            throw new UploadTooLargeException(
                    "the uploaded file is larger than the intake limit: "
                            + bytes + " > " + uploadIntakeProperties.maxFileSize().toBytes());
        if (request.desiredBytes() != null && request.desiredBytes() != bytes)
            throw new IllegalArgumentException("the file size does not match the expected value");
        var resolvedContentType = contentType == null ? Asset.defaultContentType() : contentType;
        if (request.desiredContentType() != null && !request.desiredContentType().equals(resolvedContentType))
            throw new IllegalArgumentException("the file content type does not match the expected value");
        return new ValidatedFile(extension, bytes, resolvedContentType);
    }

    /**
     * Consumes one use of the presented permission, reserves a fresh original asset id, and
     * writes the original object to the staging placement. No registry row is written. The
     * returned plan carries the upload id (the permission's, or a fresh one in permission-less
     * mode), the original-file descriptor, and the staging placement for the planned results.
     */
    PreparedUpload prepare(
            StartMediaUpload.Request request,
            ValidatedFile file,
            InputStream content,
            AssetDeliveryProtocol protocol,
            List<String> eagerNames,
            @Nullable String incomingName
    ) {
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
        var stagingPlacement = objectStore.stagingPlacement();
        for (int attempt = 1; ; attempt++) {
            var originalId = AssetId.generate();
            var source = stagingPlacement.prefixOf(originalId).resolve(entryPoint);
            try {
                objectStore.put(source, content, file.bytes(), file.contentType());
                return new PreparedUpload(
                        uploadId, originalId, originalFile, stagingPlacement, source,
                        visibility, webhookEnabled);
            } catch (ObjectAlreadyExistsException collision) {
                // A fresh UUIDv4 colliding with an existing staging key is practically impossible;
                // there is no registry row to update, so a fresh asset id is simply reserved again.
                if (attempt >= MAX_STAGING_COLLISION_ATTEMPTS)
                    throw collision;
            }
        }
    }

    record ValidatedFile(String extension, long bytes, String contentType) {
    }

    record PreparedUpload(
            UploadId uploadId,
            AssetId originalAssetId,
            OriginalFile originalFile,
            AssetPlacement stagingPlacement,
            ObjectRef source,
            UploadVisibility visibility,
            boolean webhookEnabled
    ) {
    }
}
