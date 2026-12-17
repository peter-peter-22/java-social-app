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
        var key = key("upload");
        var assetId = insertAsset();
        var permissionId = new UploadPermissionId(UUID.randomUUID());

        var upload = uploadRegistry.registerUpload(
                new NewUpload(key, assetId, UploadVisibility.PRIVATE, permissionId));

        var found = uploadRegistry.findUpload(key).orElseThrow();
        assertThat(found.id()).isEqualTo(upload.id());
        assertThat(found.assetId()).isEqualTo(assetId);
        assertThat(found.visibility()).isEqualTo(UploadVisibility.PRIVATE);
        assertThat(uploadRegistry.findUpload(key("unknown"))).isEmpty();
    }

    @Test
    void theFirstInsertUnderAKeyWinsAndTheSecondIsRejected() {
        var key = key("race");
        var first = uploadRegistry.registerUpload(
                new NewUpload(key, insertAsset(), UploadVisibility.PUBLIC, null));

        assertThatThrownBy(() -> uploadRegistry.registerUpload(
                new NewUpload(key, insertAsset(), UploadVisibility.PUBLIC, null)))
                .isInstanceOf(UploadKeyTakenException.class);
        assertThat(uploadRegistry.findUpload(key).orElseThrow().id()).isEqualTo(first.id());
    }

    @Test
    void theCallerCommitsFinalizeAndVariantsAsOneUnit() {
        var key = key("finalize");
        var original = insertAsset();
        var variant = insertAsset();
        var transformation = transformationCatalog.register(new NewNamedTransformation(
                "thumb-" + UUID.randomUUID().toString().substring(0, 8),
                new ImageTransformationSpec(null, null, null, new ImageEncoding.Jpeg(80))));
        var template = new TransactionTemplate(transactionManager);

        template.executeWithoutResult(status -> {
            assetStore.setStatus(List.of(original, variant), AssetStatus.FINALIZING, AssetStatus.READY);
            var upload = uploadRegistry.registerUpload(
                    new NewUpload(key, original, UploadVisibility.PUBLIC, new UploadPermissionId(UUID.randomUUID())));
            uploadRegistry.registerVariants(List.of(new NewVariant(
                    new VariantId(upload.id(), transformation.id()),
                    transformation.currentVersionId(), variant)));
        });

        var upload = uploadRegistry.findUpload(key).orElseThrow();
        assertThat(upload.assetId()).isEqualTo(original);
        var variants = uploadRegistry.findVariants(upload.id());
        assertThat(variants).hasSize(1);
        assertThat(variants.getFirst().assetId()).isEqualTo(variant);
    }

    @Test
    void aRolledBackFinalizeWritesNothing() {
        var key = key("rollback");
        var assetId = insertAsset();
        var template = new TransactionTemplate(transactionManager);

        assertThatThrownBy(() -> template.executeWithoutResult(status -> {
            uploadRegistry.registerUpload(new NewUpload(key, assetId, UploadVisibility.PUBLIC, null));
            throw new IllegalStateException("the application failed after the write");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(uploadRegistry.findUpload(key)).isEmpty();
    }

    @Test
    void deletesTheUploadAndItsVariants() {
        var key = key("delete");
        var original = insertAsset();
        var variant = insertAsset();
        var transformation = transformationCatalog.register(new NewNamedTransformation(
                "thumb-" + UUID.randomUUID().toString().substring(0, 8),
                new ImageTransformationSpec(null, null, null, new ImageEncoding.Jpeg(80))));
        var template = new TransactionTemplate(transactionManager);
        template.executeWithoutResult(status -> {
            var upload = uploadRegistry.registerUpload(
                    new NewUpload(key, original, UploadVisibility.PUBLIC, null));
            uploadRegistry.registerVariants(List.of(new NewVariant(
                    new VariantId(upload.id(), transformation.id()),
                    transformation.currentVersionId(), variant)));
        });
        var upload = uploadRegistry.findUpload(key).orElseThrow();

        template.executeWithoutResult(status -> {
            uploadRegistry.deleteVariants(upload.id());
            uploadRegistry.deleteUpload(upload.id());
        });

        assertThat(uploadRegistry.findUpload(key)).isEmpty();
        assertThat(uploadRegistry.findVariant(key, transformation.name())).isEmpty();
    }

    private UploadKey key(String prefix) {
        return new UploadKey(prefix + "-" + UUID.randomUUID());
    }

    private AssetId insertAsset() {
        Asset asset = assetStore.registerAsset(new NewAsset(
                AssetId.generate(),
                new AssetPlacement("eu-central-1", "uploads"),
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
