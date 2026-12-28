package com.example.social.api.media;

import com.example.media.client.MediaAdminClient;
import com.example.media.contract.upload.UploadId;
import com.example.social.contract.media.UploadPurpose;
import com.example.social.contract.media.UploadReceipt;
import com.example.social.contract.media.UploadReceiptStatus;
import com.example.social.contract.port.UploadReceiptCleanupStore;
import com.example.social.contract.user.UserId;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.observation.ObservationRegistry;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class UploadReceiptCleanupTest {
    private static final Instant NOW = Instant.parse("2026-12-27T12:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private final UploadReceiptCleanupStore store = mock();
    private final MediaAdminClient media = mock();
    private final UploadReceiptCleanupProperties properties = new UploadReceiptCleanupProperties(
            true, Duration.ofMinutes(5), Duration.ofMinutes(1), 100, 10,
            Duration.ofHours(24), Duration.ofDays(30));
    private final UploadReceiptCleanup cleanup = new UploadReceiptCleanup(
            store, media, properties, CLOCK,
            new SocialUploadMetrics(new SimpleMeterRegistry()), ObservationRegistry.NOOP);

    @Test
    void expiresStaleReceiptsThenDeletesTheirMediaAndMarksThemCleaned() {
        var receipt = receipt(UploadReceiptStatus.READY);
        when(store.findStaleUnconfirmed(any(), eq(100))).thenReturn(List.of(receipt), List.of());
        when(store.expireIfStale(eq(receipt.id()), any())).thenReturn(true);
        when(store.findExpiredWithoutMediaDeletion(100)).thenReturn(List.of(receipt), List.of());
        when(store.findPurgeableExpired(any(), eq(100))).thenReturn(List.of());
        when(store.markMediaDeleted(eq(receipt.id()), any())).thenReturn(true);

        var result = cleanup.cleanup();

        assertThat(result.expired()).isEqualTo(1);
        assertThat(result.mediaDeleted()).isEqualTo(1);
        verify(store).expireIfStale(receipt.id(), NOW.minus(properties.unconfirmedRetention()));
        verify(media).deleteUploadIfPresent(new UploadId(receipt.uploadId()));
        verify(store).markMediaDeleted(receipt.id(), NOW);
    }

    @Test
    void keepsTheReceiptExpiredWhenMediaDeletionFails() {
        var receipt = receipt(UploadReceiptStatus.READY);
        when(store.findStaleUnconfirmed(any(), eq(100))).thenReturn(List.of(receipt), List.of());
        when(store.expireIfStale(eq(receipt.id()), any())).thenReturn(true);
        when(store.findExpiredWithoutMediaDeletion(100)).thenReturn(List.of(receipt), List.of());
        when(store.findPurgeableExpired(any(), eq(100))).thenReturn(List.of());
        doThrow(new RuntimeException("media unavailable"))
                .when(media).deleteUploadIfPresent(new UploadId(receipt.uploadId()));

        var result = cleanup.cleanup();

        assertThat(result.mediaDeleted()).isZero();
        assertThat(result.retried()).isEqualTo(1);
        verify(store, never()).markMediaDeleted(any(), any());
    }

    @Test
    void purgeOnlyDeletesAlreadyCleanedExpiredRows() {
        var receipt = receipt(UploadReceiptStatus.EXPIRED);
        when(store.findStaleUnconfirmed(any(), eq(100))).thenReturn(List.of());
        when(store.findExpiredWithoutMediaDeletion(100)).thenReturn(List.of());
        when(store.findPurgeableExpired(eq(NOW.minus(properties.expiredRetention())), eq(100)))
                .thenReturn(List.of(receipt), List.of());
        when(store.deleteExpired(receipt.id())).thenReturn(true);

        var result = cleanup.cleanup();

        assertThat(result.purged()).isEqualTo(1);
        verify(store).deleteExpired(receipt.id());
    }

    private static UploadReceipt receipt(UploadReceiptStatus status) {
        return new UploadReceipt(
                UUID.randomUUID(),
                new UserId(UUID.randomUUID()),
                UploadPurpose.POST_IMAGE,
                UUID.randomUUID(),
                "image/jpeg",
                "jpg",
                status,
                NOW,
                NOW.minus(Duration.ofHours(25)),
                null);
    }
}
