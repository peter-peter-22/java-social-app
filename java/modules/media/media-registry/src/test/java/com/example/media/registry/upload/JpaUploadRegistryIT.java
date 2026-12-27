package com.example.media.registry.upload;

import com.example.cockroach_db.CockroachIntegrationTest;
import com.example.media.contract.asset.*;
import com.example.media.contract.port.AssetStore;
import com.example.media.contract.port.TransformationCatalog;
import com.example.media.contract.port.UploadRegistry;
import com.example.media.contract.transformation.ImageEncoding;
import com.example.media.contract.transformation.ImageTransformationSpec;
import com.example.media.contract.transformation.NewNamedTransformation;
import com.example.media.contract.upload.*;
import com.example.media.contract.variant.NewVariant;
import com.example.media.contract.variant.VariantId;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
class JpaUploadRegistryIT extends CockroachIntegrationTest {
    @Autowired
    private UploadRegistry uploadRegistry;
    @Autowired
    private AssetStore assetStore;
    @Autowired
    private TransformationCatalog transformationCatalog;
    @Autowired
    private PlatformTransactionManager transactionManager;

    @Test
    void registersAnUploadAndReadsItBack() {
        var uploadId = UploadId.generate();
        var assetId = insertAsset();

        var upload = uploadRegistry.registerUpload(
                new NewUpload(uploadId, "test", assetId, UploadVisibility.PRIVATE));

        var found = uploadRegistry.findUpload(uploadId).orElseThrow();
        assertThat(found.id()).isEqualTo(uploadId);
        assertThat(found.assetId()).isEqualTo(assetId);
        assertThat(found.visibility()).isEqualTo(UploadVisibility.PRIVATE);
        assertThat(uploadRegistry.findUpload(UploadId.generate())).isEmpty();
    }

    @Test
    void theFirstInsertUnderAnIdWinsAndTheSecondIsRejected() {
        var uploadId = UploadId.generate();
        var firstAsset = insertAsset();
        var first = uploadRegistry.registerUpload(
                new NewUpload(uploadId, "test", firstAsset, UploadVisibility.PUBLIC));

        assertThatThrownBy(() -> uploadRegistry.registerUpload(
                new NewUpload(uploadId, "test", insertAsset(), UploadVisibility.PUBLIC)))
                .isInstanceOf(UploadIdTakenException.class);
        assertThat(uploadRegistry.findUpload(uploadId).orElseThrow().id()).isEqualTo(first.id());
        assertThat(uploadRegistry.findUpload(uploadId).orElseThrow().assetId()).isEqualTo(firstAsset);
    }

    @Test
    void theCallerCommitsFinalizeAndVariantsAsOneUnit() {
        var uploadId = UploadId.generate();
        var original = insertAsset();
        var variant = insertAsset();
        var transformation = transformationCatalog.register(new NewNamedTransformation(
                "thumb-" + UUID.randomUUID().toString().substring(0, 8),
                new ImageTransformationSpec(null, null, null, new ImageEncoding.Jpeg(80))));
        var template = new TransactionTemplate(transactionManager);

        template.executeWithoutResult(status -> {
            assetStore.setStatus("test", List.of(original, variant), AssetStatus.FINALIZING, AssetStatus.READY);
            var upload = uploadRegistry.registerUpload(
                    new NewUpload(uploadId, "test", original, UploadVisibility.PUBLIC));
            uploadRegistry.registerVariants("test", List.of(new NewVariant(
                    new VariantId(upload.id(), transformation.id()),
                    transformation.currentVersionId(), variant)));
        });

        var upload = uploadRegistry.findUpload(uploadId).orElseThrow();
        assertThat(upload.assetId()).isEqualTo(original);
        var variants = uploadRegistry.findVariants("test", upload.id());
        assertThat(variants).hasSize(1);
        assertThat(variants.getFirst().assetId()).isEqualTo(variant);
    }

    @Test
    void aRolledBackFinalizeWritesNothing() {
        var uploadId = UploadId.generate();
        var assetId = insertAsset();
        var template = new TransactionTemplate(transactionManager);

        assertThatThrownBy(() -> template.executeWithoutResult(status -> {
            uploadRegistry.registerUpload(new NewUpload(uploadId, "test", assetId, UploadVisibility.PUBLIC));
            throw new IllegalStateException("the application failed after the write");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(uploadRegistry.findUpload(uploadId)).isEmpty();
    }

    @Test
    void deletesTheUploadAndItsVariants() {
        var uploadId = UploadId.generate();
        var original = insertAsset();
        var variant = insertAsset();
        var transformation = transformationCatalog.register(new NewNamedTransformation(
                "thumb-" + UUID.randomUUID().toString().substring(0, 8),
                new ImageTransformationSpec(null, null, null, new ImageEncoding.Jpeg(80))));
        var template = new TransactionTemplate(transactionManager);
        template.executeWithoutResult(status -> {
            var upload = uploadRegistry.registerUpload(
                    new NewUpload(uploadId, "test", original, UploadVisibility.PUBLIC));
            uploadRegistry.registerVariants("test", List.of(new NewVariant(
                    new VariantId(upload.id(), transformation.id()),
                    transformation.currentVersionId(), variant)));
        });
        var upload = uploadRegistry.findUpload(uploadId).orElseThrow();

        template.executeWithoutResult(status -> {
            uploadRegistry.deleteVariants("test", upload.id());
            uploadRegistry.deleteUpload(upload.id());
        });

        assertThat(uploadRegistry.findUpload(uploadId)).isEmpty();
        assertThat(uploadRegistry.findVariant("test", uploadId, transformation.name())).isEmpty();
    }

    private AssetId insertAsset() {
        Asset asset = assetStore.registerAsset(new NewAsset(
                AssetId.generate(),
                new AssetPlacement("test", "media"),
                AssetDeliveryProtocol.IMAGE,
                "image/jpeg",
                "original.jpg",
                "jpg",
                false,
                42,
                List.of("original.jpg")));
        return asset.id();
    }
}
