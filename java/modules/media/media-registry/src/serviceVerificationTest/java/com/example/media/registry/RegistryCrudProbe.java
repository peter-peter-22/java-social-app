package com.example.media.registry;

import com.example.media.contract.asset.AssetDeliveryProtocol;
import com.example.media.contract.asset.AssetId;
import com.example.media.contract.asset.AssetPlacement;
import com.example.media.contract.asset.ImageMetadata;
import com.example.media.contract.asset.NewAsset;
import com.example.media.contract.port.AssetStore;
import com.example.media.contract.port.TransformationCatalog;
import com.example.media.contract.port.UploadRegistry;
import com.example.media.contract.transformation.ImageEncoding;
import com.example.media.contract.transformation.ImageTransformationSpec;
import com.example.media.contract.transformation.NewNamedTransformation;
import com.example.media.contract.upload.NewUpload;
import com.example.media.contract.upload.UploadId;
import com.example.media.contract.upload.UploadVisibility;
import com.example.media.contract.variant.NewVariant;
import com.example.media.contract.variant.VariantId;
import org.springframework.context.ConfigurableApplicationContext;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The CRUD probe both verification suites run against the real registry ports: transformations,
 * assets and metadata, uploads and variants, read back through the same ports and deleted again.
 * It uses the production entities and the real Liquibase schema, not the verification spike.
 */
final class RegistryCrudProbe {

    private RegistryCrudProbe() {
    }

    static void assertCrud(ConfigurableApplicationContext context, String region) {
        var transformationCatalog = context.getBean(TransformationCatalog.class);
        var assetStore = context.getBean(AssetStore.class);
        var uploadRegistry = context.getBean(UploadRegistry.class);

        var transformation = transformationCatalog.register(new NewNamedTransformation(
                "verify-" + UUID.randomUUID(),
                new ImageTransformationSpec(null, null, null, new ImageEncoding.Jpeg(80))));
        assertThat(transformationCatalog.resolve(transformation.name())).isEqualTo(transformation);

        var original = AssetId.generate();
        assetStore.registerAsset(new NewAsset(
                original,
                new AssetPlacement(region, "media"),
                AssetDeliveryProtocol.IMAGE,
                "image/jpeg",
                "original.jpg",
                "jpg",
                false,
                42,
                List.of("original.jpg")));
        assetStore.setImageMetadata(region, original, new ImageMetadata(1920, 1080));
        assertThat(assetStore.findAsset(region, original).orElseThrow().image())
                .isEqualTo(new ImageMetadata(1920, 1080));

        var uploadId = UploadId.generate();
        var upload = uploadRegistry.registerUpload(
                new NewUpload(uploadId, region, original, UploadVisibility.PUBLIC));
        assertThat(uploadRegistry.findUpload(uploadId)).isPresent();

        var variantAsset = AssetId.generate();
        assetStore.registerAsset(new NewAsset(
                variantAsset,
                new AssetPlacement(region, "media"),
                AssetDeliveryProtocol.IMAGE,
                "image/jpeg",
                "small.jpg",
                "jpg",
                false,
                12,
                List.of("small.jpg")));
        assetStore.setImageMetadata(region, variantAsset, new ImageMetadata(320, 240));
        uploadRegistry.registerVariants(region, List.of(new NewVariant(
                new VariantId(upload.id(), transformation.id()),
                transformation.currentVersionId(),
                variantAsset)));
        assertThat(uploadRegistry.findVariants(region, upload.id())).hasSize(1);
        assertThat(uploadRegistry.findVariant(region, uploadId, transformation.name())).isPresent();

        uploadRegistry.deleteVariants(region, upload.id());
        uploadRegistry.deleteUpload(upload.id());
        assertThat(uploadRegistry.findUpload(uploadId)).isEmpty();
        assetStore.deleteAssets(region, List.of(original, variantAsset));
        assertThat(assetStore.findAsset(region, original)).isEmpty();
    }
}
