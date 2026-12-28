package com.example.media.api.cleanup;

import com.example.media.contract.asset.Asset;
import com.example.media.contract.asset.AssetDeliveryProtocol;
import com.example.media.contract.asset.AssetId;
import com.example.media.contract.asset.AssetPlacement;
import com.example.media.contract.asset.AssetStatus;
import com.example.media.contract.asset.AssetStatusConflictException;
import com.example.media.contract.port.AssetStore;
import com.example.media.contract.port.ObjectStore;
import com.example.media.registry.database.MediaRegionProperties;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.observation.ObservationRegistry;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AssetCleanupTest {
    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");
    private static final AssetPlacement PLACEMENT = new AssetPlacement("eu-west", "media");

    private final AssetStore assetStore = mock();
    private final ObjectStore objectStore = mock();
    /** Two assets per page and two pages per cycle keep the loop assertions readable. */
    private final AssetCleanupProperties properties = new AssetCleanupProperties(Duration.ofHours(1), 2, 2);
    private final AssetCleanup useCase = new AssetCleanup(
            assetStore, objectStore, properties, new MediaRegionProperties("eu-west", null),
            new TransactionTemplate(mock(PlatformTransactionManager.class)),
            Clock.fixed(NOW, ZoneOffset.UTC),
            new MediaCleanupMetrics(new SimpleMeterRegistry()),
            ObservationRegistry.NOOP);

    @Test
    void expiresTheTimedOutFinalizingAssets() {
        var stale = asset(AssetStatus.FINALIZING, NOW.minus(Duration.ofHours(2)), "original.jpg");
        var fresh = asset(AssetStatus.FINALIZING, NOW.minus(Duration.ofMinutes(5)), "original.jpg");
        when(assetStore.findAssetsInStatus("eu-west", AssetStatus.FINALIZING, Instant.EPOCH, properties.batchSize()))
                .thenReturn(List.of(stale, fresh));

        var result = useCase.cleanup();

        assertThat(result.expired()).isEqualTo(1);
        verify(assetStore).setStatus("eu-west", List.of(stale.id()), AssetStatus.FINALIZING, AssetStatus.DELETED);
        // The fresh asset of the page never becomes a cleanup target.
        verify(assetStore, never()).setStatus("eu-west", List.of(fresh.id()), AssetStatus.FINALIZING, AssetStatus.DELETED);
    }

    @Test
    void deletesTheObjectsThenTheRegistrationOfADeletedAsset() {
        var asset = asset(AssetStatus.DELETED, NOW.minus(Duration.ofDays(1)), "original.jpg", "profile.jpg");
        when(assetStore.findAssetsInStatus("eu-west", AssetStatus.DELETED, Instant.EPOCH, properties.batchSize()))
                .thenReturn(List.of(asset));

        var result = useCase.cleanup();

        assertThat(result.deleted()).isEqualTo(1);
        InOrder inOrder = inOrder(objectStore, assetStore);
        inOrder.verify(objectStore).delete(asset.prefix().resolve("original.jpg"));
        inOrder.verify(objectStore).delete(asset.prefix().resolve("profile.jpg"));
        inOrder.verify(assetStore).deleteAssets("eu-west", List.of(asset.id()));
    }

    @Test
    void keepsTheRegistrationWhenAnObjectDeletionFailsAndContinuesWithTheNextAsset() {
        var broken = asset(AssetStatus.DELETED, NOW.minus(Duration.ofDays(2)), "original.jpg");
        var healthy = asset(AssetStatus.DELETED, NOW.minus(Duration.ofDays(1)), "original.jpg");
        when(assetStore.findAssetsInStatus("eu-west", AssetStatus.DELETED, Instant.EPOCH, properties.batchSize()))
                .thenReturn(List.of(broken, healthy));
        doThrow(new RuntimeException("the object store is down"))
                .when(objectStore).delete(broken.prefix().resolve("original.jpg"));

        var result = useCase.cleanup();

        assertThat(result.deleted()).isEqualTo(1);
        assertThat(result.retried()).isEqualTo(1);
        verify(assetStore).deleteAssets("eu-west", List.of(healthy.id()));
        verify(assetStore, never()).deleteAssets("eu-west", List.of(broken.id()));
    }

    @Test
    void keepsTheRegistrationWhenTheRowDeletionFails() {
        var asset = asset(AssetStatus.DELETED, NOW.minus(Duration.ofDays(1)), "original.jpg");
        when(assetStore.findAssetsInStatus("eu-west", AssetStatus.DELETED, Instant.EPOCH, properties.batchSize()))
                .thenReturn(List.of(asset));
        doThrow(new RuntimeException("the database is down"))
                .when(assetStore).deleteAssets("eu-west", List.of(asset.id()));

        var result = useCase.cleanup();

        assertThat(result.deleted()).isZero();
        assertThat(result.retried()).isEqualTo(1);
    }

    /**
     * A page of failing assets must not stop the newer ones: the cursor moves past the page even when
     * every deletion of it failed, so the next cycle starts over and the newer assets are still
     * worked on within this one.
     */
    @Test
    void readsTheNextPageAfterAFailingPage() {
        var firstBroken = asset(AssetStatus.DELETED, NOW.minus(Duration.ofDays(3)), "original.jpg");
        var secondBroken = asset(AssetStatus.DELETED, NOW.minus(Duration.ofDays(2)), "original.jpg");
        var newer = asset(AssetStatus.DELETED, NOW.minus(Duration.ofDays(1)), "original.jpg");
        when(assetStore.findAssetsInStatus("eu-west", AssetStatus.DELETED, Instant.EPOCH, properties.batchSize()))
                .thenReturn(List.of(firstBroken, secondBroken));
        when(assetStore.findAssetsInStatus(
                "eu-west", AssetStatus.DELETED, secondBroken.createdAt(), properties.batchSize()))
                .thenReturn(List.of(newer));
        doThrow(new RuntimeException("the object store is down"))
                .when(objectStore).delete(firstBroken.prefix().resolve("original.jpg"));
        doThrow(new RuntimeException("the object store is down"))
                .when(objectStore).delete(secondBroken.prefix().resolve("original.jpg"));

        var result = useCase.cleanup();

        assertThat(result.deleted()).isEqualTo(1);
        assertThat(result.retried()).isEqualTo(2);
        verify(objectStore).delete(newer.prefix().resolve("original.jpg"));
        verify(assetStore).deleteAssets("eu-west", List.of(newer.id()));
    }

    @Test
    void toleratesALostFinalizingTransition() {
        var stale = asset(AssetStatus.FINALIZING, NOW.minus(Duration.ofHours(2)), "original.jpg");
        when(assetStore.findAssetsInStatus("eu-west", AssetStatus.FINALIZING, Instant.EPOCH, properties.batchSize()))
                .thenReturn(List.of(stale));
        doThrow(new AssetStatusConflictException("could not move every asset from FINALIZING to DELETED"))
                .when(assetStore).setStatus(eq("eu-west"), any(), eq(AssetStatus.FINALIZING), eq(AssetStatus.DELETED));

        var result = useCase.cleanup();

        assertThat(result.expired()).isZero();
    }

    @Test
    void doesNothingWhenThereIsNothingToClean() {
        var result = useCase.cleanup();

        assertThat(result).isEqualTo(new AssetCleanup.Result(0, 0, 0));
        verifyNoInteractions(objectStore);
        verify(assetStore, never()).setStatus(any(), any(), any(), any());
        verify(assetStore, never()).deleteAssets(any(), any());
    }

    @Test
    void rejectsANonPositiveCleanupPolicy() {
        assertThatThrownBy(() -> new AssetCleanupProperties(Duration.ZERO, 10, 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AssetCleanupProperties(Duration.ofHours(1), 0, 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AssetCleanupProperties(Duration.ofHours(1), 10, 0))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static Asset asset(AssetStatus status, Instant createdAt, String... objects) {
        return new Asset(
                AssetId.generate(),
                PLACEMENT,
                status,
                AssetDeliveryProtocol.IMAGE,
                "image/jpeg",
                objects[0],
                "jpg",
                objects.length > 1,
                42,
                List.of(objects),
                null,
                null,
                createdAt);
    }
}
