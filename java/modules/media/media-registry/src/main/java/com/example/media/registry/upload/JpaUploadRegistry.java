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
import com.example.media.registry.asset.AssetCrudRepository;
import com.example.media.registry.asset.AssetEntity;
import com.example.media.registry.asset.AssetEntityId;
import com.example.media.registry.asset.ImageMetadataCrudRepository;
import com.example.media.registry.asset.ImageMetadataEntityId;
import com.example.media.registry.asset.VideoMetadataCrudRepository;
import com.example.media.registry.asset.VideoMetadataEntityId;
import com.example.media.registry.transformation.NamedTransformationCrudRepository;
import com.example.media.registry.transformation.NamedTransformationEntity;
import com.example.media.registry.transformation.TransformationVersionCrudRepository;
import com.example.media.registry.variant.VariantCrudRepository;
import com.example.media.registry.variant.VariantEntity;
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
import java.util.UUID;

/**
 * The upload rows: uploads and variants.
 *
 * <p>Each method is one operation that joins the caller's transaction. The upload id is the
 * primary key of the upload row, so the first insert wins and a duplicate primary key is reported
 * as {@link UploadIdTakenException}. Upload lookup by id is the one global lookup; variant and
 * manifest child queries are scoped to the upload's region.</p>
 */
@Repository
@RequiredArgsConstructor
@NullMarked
public class JpaUploadRegistry implements UploadRegistry {
    private final UploadCrudRepository uploadCrudRepository;
    private final VariantCrudRepository variantCrudRepository;
    private final AssetCrudRepository assetCrudRepository;
    private final ImageMetadataCrudRepository imageMetadataCrudRepository;
    private final VideoMetadataCrudRepository videoMetadataCrudRepository;
    private final NamedTransformationCrudRepository namedTransformationCrudRepository;
    private final TransformationVersionCrudRepository transformationVersionCrudRepository;
    private final EntityManager entityManager;

    @Override
    @Transactional
    public Upload registerUpload(NewUpload insert) throws UploadIdTakenException {
        // The upload id is the caller's identity (from the permission or the upload start) and is
        // the row's primary key: it is assigned here, so the insert is the one global uniqueness
        // check of a finalization and a competing insert fails on the primary key.
        var entity = UploadEntity.builder()
                .id(insert.uploadId().value())
                .region(insert.region())
                .assetId(insert.assetId().value())
                .visibility(insert.visibility())
                .incomingTransformationVersionId(insert.incomingTransformationVersionId() == null
                        ? null
                        : insert.incomingTransformationVersionId().value())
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
    public void registerVariants(String region, Collection<NewVariant> variants) {
        for (var variant : variants) {
            try {
                variantCrudRepository.saveAndFlush(variantEntity(region, variant));
            } catch (DataIntegrityViolationException e) {
                throw new IllegalStateException("variant already exists for " + variant.id(), e);
            }
        }
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Upload> findUpload(UploadId id) {
        return uploadCrudRepository.findById(id.value()).map(UploadEntity::toModel);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<UploadManifest> findManifest(UploadId id) {
        var upload = uploadCrudRepository.findById(id.value()).orElse(null);
        if (upload == null)
            return Optional.empty();
        var region = upload.getRegion();
        var asset = assetOf(region, upload.getAssetId());
        if (asset.getStatus() != AssetStatus.READY)
            return Optional.empty();
        var variants = variantCrudRepository.findAllByRegionAndUploadId(region, upload.getId());
        var variantAssets = new java.util.HashMap<UUID, AssetEntity>();
        for (var variant : variants) {
            var variantAsset = assetOf(region, variant.getAssetId());
            if (variantAsset.getStatus() != AssetStatus.READY)
                return Optional.empty();
            variantAssets.put(variant.getAssetId(), variantAsset);
        }

        String sourceTransformationName = null;
        String sourceTransformationVersionId = null;
        if (upload.getIncomingTransformationVersionId() != null) {
            var version = transformationVersionCrudRepository
                    .findById(upload.getIncomingTransformationVersionId())
                    .orElseThrow(() -> new IllegalStateException(
                            "the incoming transformation version of upload " + upload.getId() + " is missing"));
            sourceTransformationName = version.getNamedTransformationEntity().getName();
            sourceTransformationVersionId = version.getId().toString();
        }

        var original = new ManifestOriginal(
                manifestAsset(region, asset), sourceTransformationName, sourceTransformationVersionId);
        var manifestVariants = variants.stream()
                .map(variant -> new ManifestVariant(
                        namedTransformationName(variant.getNamedTransformationId()),
                        variant.getTransformationVersionId().toString(),
                        manifestAsset(region, variantAssets.get(variant.getAssetId()))))
                .toList();
        return Optional.of(new UploadManifest(
                new UploadId(upload.getId()), upload.getVisibility(), original, manifestVariants));
    }

    private AssetEntity assetOf(String region, UUID assetId) {
        return assetCrudRepository.findById(new AssetEntityId(region, assetId))
                .orElseThrow(() -> new IllegalStateException(
                        "asset " + assetId + " is missing in region " + region));
    }

    private String namedTransformationName(UUID namedTransformationId) {
        return namedTransformationCrudRepository.findById(namedTransformationId)
                .map(NamedTransformationEntity::getName)
                .orElseThrow(() -> new IllegalStateException(
                        "named transformation " + namedTransformationId + " is missing"));
    }

    private ManifestAsset manifestAsset(String region, AssetEntity asset) {
        var image = imageMetadataCrudRepository
                .findById(new ImageMetadataEntityId(region, asset.getId()))
                .orElse(null);
        var video = videoMetadataCrudRepository
                .findById(new VideoMetadataEntityId(region, asset.getId()))
                .orElse(null);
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
    public Optional<Variant> findVariant(String region, UploadId uploadId, String transformationName) {
        var namedTransformationId = namedTransformationCrudRepository.findByName(transformationName)
                .map(NamedTransformationEntity::getId);
        if (namedTransformationId.isEmpty())
            return Optional.empty();
        return variantCrudRepository
                .findByRegionAndUploadIdAndNamedTransformationId(
                        region, uploadId.value(), namedTransformationId.get())
                .map(VariantEntity::toModel);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Variant> findVariants(String region, UploadId uploadId) {
        return variantCrudRepository.findAllByRegionAndUploadId(region, uploadId.value()).stream()
                .map(VariantEntity::toModel)
                .toList();
    }

    @Override
    @Transactional
    public void deleteVariants(String region, UploadId uploadId) {
        variantCrudRepository.deleteAllByRegionAndUploadId(region, uploadId.value());
    }

    @Override
    @Transactional
    public void deleteUpload(UploadId uploadId) {
        uploadCrudRepository.deleteById(uploadId.value());
        uploadCrudRepository.flush();
    }

    private VariantEntity variantEntity(String region, NewVariant variant) {
        return VariantEntity.builder()
                .region(region)
                .uploadId(variant.id().uploadId().value())
                .namedTransformationId(variant.id().namedTransformationId().value())
                .transformationVersionId(variant.versionId().value())
                .assetId(variant.assetId().value())
                .build();
    }

    /**
     * Whether the failed write is the upload primary-key collision: the SQLState is the unique
     * violation and the constraint is the upload primary key (not the local asset uniqueness).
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
