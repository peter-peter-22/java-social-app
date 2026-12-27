package com.example.media.registry.asset;

import com.example.cockroach_db.CockroachIntegrationTest;
import com.example.media.contract.asset.*;
import com.example.media.contract.port.AssetStore;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
class JpaAssetStoreIT extends CockroachIntegrationTest {
    @Autowired
    private AssetStore assetStore;
    @Autowired
    private ImageMetadataCrudRepository imageMetadataCrudRepository;

    @Test
    void registersTheAssetInFinalizingStatus() {
        var id = AssetId.generate();

        var asset = assetStore.registerAsset(newAsset(id));

        assertThat(asset.id()).isEqualTo(id);
        assertThat(asset.status()).isEqualTo(AssetStatus.FINALIZING);
        assertThat(asset.placement()).isEqualTo(new AssetPlacement("test", "media"));
        assertThat(asset.deliveryProtocol()).isEqualTo(AssetDeliveryProtocol.IMAGE);
        assertThat(asset.contentType()).isEqualTo("image/jpeg");
        assertThat(asset.entryPoint()).isEqualTo("original.jpg");
        assertThat(asset.extension()).isEqualTo("jpg");
        assertThat(asset.directory()).isFalse();
        assertThat(asset.bytes()).isEqualTo(42);
        assertThat(asset.objects()).containsExactly("original.jpg");
        assertThat(asset.image()).isNull();
        assertThat(asset.video()).isNull();
        assertThat(asset.createdAt()).isNotNull();
        assertThat(assetStore.findAsset("test", id)).isPresent();
    }

    @Test
    void setImageMetadataAttachesTheRecordAndDeletingTheAssetCascadesIt() {
        var id = AssetId.generate();
        assetStore.registerAsset(newAsset(id));
        var metadata = new ImageMetadata(1920, 1080);

        assetStore.setImageMetadata("test", id, metadata);

        var inserted = imageMetadataCrudRepository.findById(new ImageMetadataEntityId("test", id.value()));
        assertThat(inserted).isPresent();
        assertThat(inserted.orElseThrow().toModel()).isEqualTo(metadata);
        assertThat(assetStore.findAsset("test", id).orElseThrow().image()).isEqualTo(metadata);

        assetStore.deleteAssets("test", List.of(id));

        assertThat(assetStore.findAsset("test", id)).isEmpty();
        assertThat(imageMetadataCrudRepository.findById(new ImageMetadataEntityId("test", id.value()))).isEmpty();
    }

    @Test
    void setVideoMetadataAttachesTheRecord() {
        var id = AssetId.generate();
        assetStore.registerAsset(newAsset(id));
        var metadata = new VideoMetadata(1280, 720, 1_000);

        assetStore.setVideoMetadata("test", id, metadata);

        assertThat(assetStore.findAsset("test", id).orElseThrow().video()).isEqualTo(metadata);
    }

    @Test
    void settingMetadataOnMissingAssetThrows() {
        var id = AssetId.generate();

        var imageMetadata = new ImageMetadata(1280, 720);
        assertThatThrownBy(() -> assetStore.setImageMetadata("test", id, imageMetadata)).hasCauseInstanceOf(ConstraintViolationException.class);

        var videoMetadata = new VideoMetadata(1280, 720, 1_000);
        assertThatThrownBy(() -> assetStore.setVideoMetadata("test", id, videoMetadata)).hasCauseInstanceOf(ConstraintViolationException.class);
    }

    @Test
    void setStatusMovesEveryGivenAssetFromTheExpectedStatus() {
        var first = AssetId.generate();
        var second = AssetId.generate();
        assetStore.registerAsset(newAsset(first));
        assetStore.registerAsset(newAsset(second));

        assetStore.setStatus("test", List.of(first, second), AssetStatus.FINALIZING, AssetStatus.READY);

        assertThat(assetStore.findAsset("test", first).orElseThrow().status()).isEqualTo(AssetStatus.READY);
        assertThat(assetStore.findAsset("test", second).orElseThrow().status()).isEqualTo(AssetStatus.READY);
    }

    @Test
    void setStatusRefusesToMoveAnAssetThatIsNotInTheExpectedStatus() {
        var finalizing = AssetId.generate();
        var ready = AssetId.generate();
        assetStore.registerAsset(newAsset(finalizing));
        assetStore.registerAsset(newAsset(ready));
        assetStore.setStatus("test", List.of(ready), AssetStatus.FINALIZING, AssetStatus.READY);

        // One asset of the batch is not finalizing: nothing is written, not even its status.
        assertThatThrownBy(() -> assetStore.setStatus(
                "test", List.of(finalizing, ready), AssetStatus.FINALIZING, AssetStatus.DELETED))
                .isInstanceOf(AssetStatusConflictException.class);

        assertThat(assetStore.findAsset("test", finalizing).orElseThrow().status()).isEqualTo(AssetStatus.FINALIZING);
        assertThat(assetStore.findAsset("test", ready).orElseThrow().status()).isEqualTo(AssetStatus.READY);
    }

    @Test
    void findAssetsInStatusScansByCursorInRegistrationOrder() {
        var first = AssetId.generate();
        var second = AssetId.generate();
        var finalizing = AssetId.generate();
        var firstAsset = assetStore.registerAsset(newAsset(first));
        var secondAsset = assetStore.registerAsset(newAsset(second));
        assetStore.registerAsset(newAsset(finalizing));
        assetStore.setStatus("test", List.of(first, second), AssetStatus.FINALIZING, AssetStatus.DELETED);

        // The integration tests share one database, so the assertions stay relative to this test's
        // rows: the scan is ordered by registration and a page is the prefix of the whole scan.
        var all = assetStore.findAssetsInStatus("test", AssetStatus.DELETED, Instant.EPOCH, 10_000);
        assertThat(all).isSortedAccordingTo(Comparator.comparing(Asset::createdAt));
        assertThat(all).extracting(Asset::id).containsSubsequence(first, second);
        var firstPage = assetStore.findAssetsInStatus("test", AssetStatus.DELETED, Instant.EPOCH, 1);
        assertThat(firstPage).hasSize(1);
        assertThat(firstPage.getFirst().id()).isEqualTo(all.getFirst().id());

        // The cursor of an asset's registration skips that asset and everything registered before it.
        assertThat(assetStore.findAssetsInStatus("test", AssetStatus.DELETED, firstAsset.createdAt(), 10_000))
                .extracting(Asset::id)
                .doesNotContain(first)
                .contains(second);
        assertThat(assetStore.findAssetsInStatus("test", AssetStatus.DELETED, secondAsset.createdAt(), 10_000))
                .extracting(Asset::id)
                .doesNotContain(first, second);

        // The scan filters by status.
        assertThat(assetStore.findAssetsInStatus("test", AssetStatus.READY, Instant.EPOCH, 10_000))
                .extracting(Asset::id)
                .doesNotContain(finalizing);
    }

    private NewAsset newAsset(AssetId id) {
        return new NewAsset(
                id,
                new AssetPlacement("test", "media"),
                AssetDeliveryProtocol.IMAGE,
                "image/jpeg",
                "original.jpg",
                "jpg",
                false,
                42,
                List.of("original.jpg"));
    }
}
