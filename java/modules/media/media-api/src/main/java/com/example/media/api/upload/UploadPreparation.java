package com.example.media.api.upload;

import com.example.media.api.security.UploadPermissionValidator;
import com.example.media.contract.asset.AssetDeliveryProtocol;
import com.example.media.contract.asset.AssetId;
import com.example.media.contract.asset.AssetPlacement;
import com.example.media.contract.asset.NewAsset;
import com.example.media.contract.object.ObjectContentTypes;
import com.example.media.contract.object.ObjectLifetime;
import com.example.media.contract.object.ObjectRef;
import com.example.media.contract.port.AssetStore;
import com.example.media.contract.port.ObjectStore;
import com.example.media.contract.port.UploadRegistry;
import com.example.media.contract.upload.AttemptId;
import com.example.media.contract.upload.NewUploadAttempt;
import com.example.media.contract.upload.UploadKey;
import com.example.media.contract.upload.UploadVisibility;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.InputStream;
import java.util.List;

/** Shared validation, transactional reservation, and original-object storage for every upload. */
@Service
@RequiredArgsConstructor
public class UploadPreparation {
    private final UploadRegistry uploadRegistry;
    private final AssetStore assetStore;
    private final ObjectStore objectStore;
    private final UploadPermissionValidator uploadPermissionValidator;
    private final TransactionTemplate transactions;

    /** Pure validation, before transformation resolution or any reservation and storage calls. */
    ValidatedFile validate(StartMediaUpload.Request request, long bytes, @Nullable String contentType) {
        var key = request.uploadKey() == null ? null : new UploadKey(request.uploadKey());
        var extension = request.extension();
        if (extension == null || extension.isBlank())
            throw new IllegalArgumentException("the extension of the upload is required");
        if (bytes <= 0)
            throw new IllegalArgumentException("the uploaded file is empty");
        if (request.desiredBytes() != null && request.desiredBytes() != bytes)
            throw new IllegalArgumentException("the file size does not match the expected value");
        var resolvedContentType = contentType == null ? ObjectContentTypes.defaultContentType() : contentType;
        if (request.desiredContentType() != null && !request.desiredContentType().equals(resolvedContentType))
            throw new IllegalArgumentException("the file content type does not match the expected value");
        return new ValidatedFile(key, extension, bytes, resolvedContentType);
    }

    /** Call only after the media-specific transformation checks have succeeded. */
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
        var reservation = transactions.execute(_ -> {
            var permission = uploadPermissionValidator.consume(
                    request.permission(),
                    new UploadPermissionValidator.Constraints(
                            request.uploadKey(), file.extension(), file.contentType(), file.bytes(), eagerNames, incomingName));
            var key = permission == null ? file.key() : permission.uploadKey();
            if (key == null)
                throw new IllegalArgumentException("the upload key is required");
            var visibility = permission == null ? UploadVisibility.PUBLIC : permission.visibility();
            uploadRegistry.openOrGetProcess(key);
            assetStore.registerAsset(new NewAsset(
                    originalId, placement, protocol, file.contentType(), entryPoint, file.extension(),
                    false, file.bytes(), List.of(entryPoint)));
            var attemptId = uploadRegistry.createAttempt(new NewUploadAttempt(
                    key, originalId, eagerNames, incomingName, visibility, permission == null ? null : permission.id()));
            uploadRegistry.activateAttempt(key, attemptId);
            return new PreparedUpload(key, attemptId, placement, placement.prefixOf(originalId).resolve(entryPoint));
        });
        // Remote storage stays outside the transaction; unfinished uploads retain the cleanup policy.
        objectStore.put(reservation.source(), content, file.bytes(), file.contentType(), ObjectLifetime.TEMPORARY);
        return reservation;
    }

    record ValidatedFile(@Nullable UploadKey key, String extension, long bytes, String contentType) {
    }

    record PreparedUpload(UploadKey key, AttemptId attemptId, AssetPlacement placement, ObjectRef source) {
    }
}