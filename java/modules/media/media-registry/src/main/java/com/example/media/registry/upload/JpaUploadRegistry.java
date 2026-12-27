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
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * The upload rows: uploads and variants.
 *
 * <p>Each method is one operation that joins the caller's transaction. The upload id is the
 * primary key of the upload row, so the first insert wins and a duplicate primary key is reported
 * as {@link UploadIdTakenException}.</p>
 */
@Repository
@RequiredArgsConstructor
@NullMarked
public class JpaUploadRegistry implements UploadRegistry {
    private final UploadCrudRepository uploadCrudRepository;
    private final VariantCrudRepository variantCrudRepository;
    private final ImageMetadataCrudRepository imageMetadataCrudRepository;
    private final VideoMetadataCrudRepository videoMetadataCrudRepository;
    private final EntityManager entityManager;

    @Override
    @Transactional
    public Upload registerUpload(NewUpload insert) throws UploadIdTakenException {
        // The upload id is the caller's identity (from the permission or the upload start) and is
        // the row's primary key: it is assigned here, so the insert is the one global uniqueness
        // check of a finalization and a competing insert fails on the primary key.
        var entity = UploadEntity.builder()
                .id(insert.uploadId().value())
                .asset(entityManager.getReference(AssetEntity.class, insert.assetId().value()))
                .visibility(insert.visibility())
                .incomingTransformationVersion(insert.incomingTransformationVersionId() == null
                        ? null
                        : entityManager.getReference(
                                TransformationVersionEntity.class,
                                insert.incomingTransformationVersionId().value()))
                .build();
        try {
            entityManager.persist(entity);
            entityManager.flush();
        } catch (RuntimeException e) {
            if (isUploadIdTaken(e)) {
                throw new UploadIdTakenException(
                        "an upload already exists with id: " + insert.uploadId().value());
            }
            throw e;
        }
        return entity.toModel();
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
    public Optional<Upload> findUpload(UploadId id) {
        return uploadCrudRepository.findByIdWithAsset(id.value()).map(UploadEntity::toModel);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<UploadManifest> findManifest(UploadId id) {
        var upload = uploadCrudRepository.findByIdWithAsset(id.value()).orElse(null);
        if (upload == null || upload.getAsset().getStatus() != AssetStatus.READY)
            return Optional.empty();
        var variants = variantCrudRepository.findAllByUploadId(upload.getId());
        if (variants.stream().anyMatch(variant -> variant.getAsset().getStatus() != AssetStatus.READY))
            return Optional.empty();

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
                new UploadId(upload.getId()), upload.getVisibility(), original, manifestVariants));
    }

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
    public Optional<Variant> findVariant(UploadId uploadId, String transformationName) {
        return variantCrudRepository.findByUploadIdAndTransformationName(uploadId.value(), transformationName)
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

    /**
     * Whether the failed write is the upload primary-key collision: the SQLState is the unique
     * violation and the constraint is the upload primary key (not the asset-id uniqueness).
     */
    private static boolean isUploadIdTaken(Throwable exception) {
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sqlException
                    && SQLErrorCodes.UNIQUE_VIOLATION.equals(sqlException.getSQLState())
                    && sqlException.getMessage() != null
                    && sqlException.getMessage().contains("upload_pkey")) {
                return true;
            }
        }
        return false;
    }
}
