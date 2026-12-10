package com.example.media.registry.upload;

import com.example.cockroach_db.SQLErrorCodes;
import com.example.media.contract.asset.AssetStatus;
import com.example.media.contract.manifest.ManifestAsset;
import com.example.media.contract.manifest.ManifestOriginal;
import com.example.media.contract.manifest.ManifestVariant;
import com.example.media.contract.manifest.UploadManifest;
import com.example.media.contract.port.UploadRegistry;
import com.example.media.contract.upload.*;
import com.example.media.contract.variant.NewVariant;
import com.example.media.contract.variant.Variant;
import com.example.media.registry.asset.AssetEntity;
import com.example.media.registry.asset.ImageMetadataCrudRepository;
import com.example.media.registry.asset.VideoMetadataCrudRepository;
import com.example.media.registry.transformation.NamedTransformationEntity;
import com.example.media.registry.transformation.TransformationVersionEntity;
import com.example.media.registry.variant.VariantCrudRepository;
import com.example.media.registry.variant.VariantEntity;
import com.example.media.registry.variant.VariantEntityId;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.SQLException;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * The upload lifecycle rows: processes, attempts, uploads, and variants.
 *
 * <p>Each method is one operation that joins the caller's transaction. The finalize transaction
 * boundary belongs to the application service, not to this adapter: the finalize sequence is the
 * caller's ordering of {@link #registerUpload}, {@link #registerVariants}, the asset status update,
 * and {@link #finishAttempt} inside one commit. The deletion is ordered the same way:
 * {@link #deleteVariants} before {@link #deleteUpload}, with the asset status update in the same
 * commit.</p>
 */
@Repository
@RequiredArgsConstructor
@NullMarked
public class JpaUploadRegistry implements UploadRegistry {
    private final UploadProcessCrudRepository uploadProcessCrudRepository;
    private final UploadAttemptCrudRepository uploadAttemptCrudRepository;
    private final UploadCrudRepository uploadCrudRepository;
    private final VariantCrudRepository variantCrudRepository;
    private final ImageMetadataCrudRepository imageMetadataCrudRepository;
    private final VideoMetadataCrudRepository videoMetadataCrudRepository;
    private final EntityManager entityManager;

    @Override
    @Transactional
    public UploadProcess openOrGetProcess(UploadKey key) {
        uploadProcessCrudRepository.insertIfNotExists(key.value());
        // The native insert creates the row when it is missing and never collides with a concurrent
        // opener; the locked read then returns the row with its references under the caller's lock.
        return uploadProcessCrudRepository.findByUploadKeyForUpdate(key.value())
                .orElseThrow()
                .toModel();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<UploadProcess> findProcess(UploadKey key) {
        return uploadProcessCrudRepository.findByUploadKey(key.value())
                .map(UploadProcessEntity::toModel);
    }

    @Override
    @Transactional
    public AttemptId createAttempt(NewUploadAttempt insert) {
        var entity = uploadAttemptCrudRepository.saveAndFlush(UploadAttemptEntity.builder()
                .uploadProcess(entityManager.getReference(UploadProcessEntity.class, insert.key().value()))
                .eagerTransformationNames(List.copyOf(insert.eagerTransformationNames()))
                .incomingTransformationName(insert.incomingTransformationName())
                .visibility(insert.visibility())
                .uploadPermission(insert.uploadPermissionId() == null
                        ? null
                        : entityManager.getReference(
                                UploadPermissionEntity.class, insert.uploadPermissionId().value()))
                .originalAsset(entityManager.getReference(AssetEntity.class, insert.originalAssetId().value()))
                .status(UploadAttemptStatus.PENDING)
                .build());
        return new AttemptId(entity.getAttemptId());
    }

    @Override
    @Transactional
    public void activateAttempt(UploadKey key, AttemptId attemptId) throws UploadAlreadyFinishedException {
        var process = uploadProcessCrudRepository.findByUploadKeyForUpdate(key.value()).orElseThrow();
        if (process.getUpload() != null) {
            throw new UploadAlreadyFinishedException(
                    "the upload process " + key.value() + " is already finished, its attempt cannot be replaced");
        }
        process.setActiveAttempt(entityManager.getReference(UploadAttemptEntity.class, attemptId.value()));
        uploadProcessCrudRepository.saveAndFlush(process);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<UploadAttempt> findAttempt(AttemptId id) {
        return uploadAttemptCrudRepository.findWithReferencesByAttemptId(id.value())
                .map(UploadAttemptEntity::toModel);
    }

    @Override
    @Transactional
    public void finishAttempt(AttemptId id, AttemptOutcome outcome) {
        var attempt = uploadAttemptCrudRepository.findByAttemptIdForUpdate(id.value()).orElseThrow();
        attempt.setStatus(outcome == AttemptOutcome.SUCCESS
                ? UploadAttemptStatus.SUCCESS
                : UploadAttemptStatus.FAILED);
        attempt.setFinishedAt(Instant.now());
        uploadAttemptCrudRepository.saveAndFlush(attempt);
    }

    @Override
    @Transactional
    public int failAttemptsOfDeletedAssets(Instant now) {
        // One statement for every stale attempt: the cleanup runs on a schedule, so a per-row loop
        // would add round trips that grow with the backlog. Attempts that already reached a terminal
        // status are never touched.
        return uploadAttemptCrudRepository.failPendingAttemptsOfDeletedAssets(
                UploadAttemptStatus.PENDING,
                UploadAttemptStatus.FAILED,
                AssetStatus.DELETED,
                now);
    }

    @Override
    @Transactional
    public Upload registerUpload(NewUpload insert) throws UploadKeyTakenException, AttemptNotActiveException {
        var process = uploadProcessCrudRepository.findByUploadKeyForUpdate(insert.key().value())
                .orElseThrow(() -> new AttemptNotActiveException(
                        "there is no upload process with key " + insert.key().value()));
        if (process.getUpload() != null) {
            throw new AttemptNotActiveException(
                    "the upload process " + insert.key().value() + " already has its upload");
        }
        var activeAttemptId = process.getActiveAttempt() == null
                ? null
                : process.getActiveAttempt().getAttemptId();
        if (!insert.attemptId().value().equals(activeAttemptId)) {
            throw new AttemptNotActiveException(
                    "the attempt %s is not the active attempt of the upload process %s"
                            .formatted(insert.attemptId().value(), insert.key().value()));
        }

        UploadEntity upload;
        try {
            upload = uploadCrudRepository.saveAndFlush(UploadEntity.builder()
                    .uploadKey(insert.key().value())
                    .asset(entityManager.getReference(AssetEntity.class, insert.assetId().value()))
                    .visibility(insert.visibility())
                    .incomingTransformationVersion(insert.incomingTransformationVersionId() == null
                            ? null
                            : entityManager.getReference(
                                    TransformationVersionEntity.class,
                                    insert.incomingTransformationVersionId().value()))
                    .build());
        } catch (DataIntegrityViolationException e) {
            if (isUploadKeyTaken(e)) {
                throw new UploadKeyTakenException("an upload already exists with key: " + insert.key().value());
            }
            throw e;
        }

        process.setUpload(upload);
        uploadProcessCrudRepository.saveAndFlush(process);
        return upload.toModel();
    }

    @Override
    @Transactional
    public void registerVariants(Collection<NewVariant> variants) {
        for (var variant : variants) {
            try {
                variantCrudRepository.saveAndFlush(variantEntity(variant));
            } catch (DataIntegrityViolationException e) {
                throw new IllegalStateException("variant already exists for " + variant.id(), e);
            }
        }
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Upload> findUpload(UploadKey key) {
        return uploadCrudRepository.findByUploadKeyWithAsset(key.value()).map(UploadEntity::toModel);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<UploadManifest> findManifest(UploadKey key) {
        var upload = uploadCrudRepository.findByUploadKeyWithAsset(key.value()).orElse(null);
        if (upload == null || upload.getAsset().getStatus() != AssetStatus.READY)
            return Optional.empty();
        var variants = variantCrudRepository.findAllByUploadId(upload.getId());
        if (variants.stream().anyMatch(variant -> variant.getAsset().getStatus() != AssetStatus.READY))
            return Optional.empty();

        var process = uploadProcessCrudRepository.findByUploadKey(key.value()).orElse(null);
        var permissionId = process == null || process.getActiveAttempt() == null
                ? null
                : uploadAttemptCrudRepository
                        .findWithReferencesByAttemptId(process.getActiveAttempt().getAttemptId())
                        .map(UploadAttemptEntity::getUploadPermission)
                        .map(permission -> permission.getId().toString())
                        .orElse(null);

        var sourceTransformation = upload.getIncomingTransformationVersion();
        var original = new ManifestOriginal(
                manifestAsset(upload.getAsset()),
                sourceTransformation == null ? null : sourceTransformation.getNamedTransformationEntity().getName(),
                sourceTransformation == null ? null : sourceTransformation.getId().toString());
        var manifestVariants = variants.stream()
                .map(variant -> new ManifestVariant(
                        variant.getNamedTransformationEntity().getName(),
                        variant.getTransformationVersionEntity().getId().toString(),
                        manifestAsset(variant.getAsset())))
                .toList();
        return Optional.of(new UploadManifest(
                upload.getUploadKey(), permissionId, upload.getVisibility(), original, manifestVariants));
    }

    /** Maps the public display facts of one ready asset, rejecting a corrupt metadata state. */
    private ManifestAsset manifestAsset(AssetEntity asset) {
        var image = imageMetadataCrudRepository.findById(asset.getId()).orElse(null);
        var video = videoMetadataCrudRepository.findById(asset.getId()).orElse(null);
        if ((image == null) == (video == null)) {
            throw new IllegalStateException(
                    "a ready asset must have exactly one metadata record: " + asset.getId());
        }
        return new ManifestAsset(
                Long.toString(asset.getCreatedAt().toEpochMilli()),
                asset.getDeliveryProtocol(),
                asset.getContentType(),
                asset.getExtension(),
                image == null ? null : image.toModel(),
                video == null ? null : video.toModel());
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Variant> findVariant(UploadKey key, String transformationName) {
        return variantCrudRepository.findByUploadKeyAndTransformationName(key.value(), transformationName)
                .map(VariantEntity::toModel);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Variant> findVariants(UploadId uploadId) {
        return variantCrudRepository.findAllByUploadId(uploadId.value()).stream()
                .map(VariantEntity::toModel)
                .toList();
    }

    @Override
    @Transactional
    public void deleteVariants(UploadId uploadId) {
        variantCrudRepository.deleteAllByUploadId(uploadId.value());
    }

    @Override
    @Transactional
    public void deleteUpload(UploadId uploadId) {
        // The process's upload reference is cleared by the upload_id foreign key, so the process and
        // its attempts keep their rows. The assets keep their rows too; the caller marks them.
        uploadCrudRepository.deleteById(uploadId.value());
        uploadCrudRepository.flush();
    }

    private VariantEntity variantEntity(NewVariant variant) {
        return VariantEntity.builder()
                .id(new VariantEntityId(
                        variant.id().uploadId().value(),
                        variant.id().namedTransformationId().value()))
                .uploadEntity(entityManager.getReference(UploadEntity.class, variant.id().uploadId().value()))
                .namedTransformationEntity(entityManager.getReference(
                        NamedTransformationEntity.class, variant.id().namedTransformationId().value()))
                .transformationVersionEntity(entityManager.getReference(
                        TransformationVersionEntity.class, variant.versionId().value()))
                .asset(entityManager.getReference(AssetEntity.class, variant.assetId().value()))
                .build();
    }

    private static boolean isUploadKeyTaken(DataIntegrityViolationException exception) {
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sqlException
                    && SQLErrorCodes.UNIQUE_VIOLATION.equals(sqlException.getSQLState())
                    && sqlException.getMessage().contains("upload_key_unique")) {
                return true;
            }
        }
        return false;
    }
}
