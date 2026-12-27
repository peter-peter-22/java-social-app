package com.example.social.registry;

import com.example.cockroach_db.CockroachIntegrationTest;
import com.example.social.contract.media.UploadPurpose;
import com.example.social.contract.media.UploadReceipt;
import com.example.social.contract.media.UploadReceiptStatus;
import com.example.social.contract.port.UploadReceiptCleanupStore;
import com.example.social.contract.port.UploadReceiptRegistry;
import com.example.social.contract.user.UserId;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@Transactional
class UploadReceiptCleanupStoreIT extends CockroachIntegrationTest {
    private static final Instant NOW = Instant.parse("2026-12-27T12:00:00Z");

    @Autowired
    SocialUserStore users;

    @Autowired
    UploadReceiptRegistry registry;

    @Autowired
    UploadReceiptCleanupStore cleanup;

    @Test
    void expiresOnlyStaleUnconfirmedReceiptsAndTracksMediaDeletion() {
        var owner = new UserId(users.create("cleanup@example.com", "hash").getId());
        var expired = create(owner, UploadReceiptStatus.READY, NOW.minusSeconds(3600));
        var confirmed = create(owner, UploadReceiptStatus.CONFIRMED, NOW.minusSeconds(3600));
        var fresh = create(owner, UploadReceiptStatus.ISSUED, NOW);

        assertThat(cleanup.findStaleUnconfirmed(NOW.minusSeconds(1800), 10))
                .extracting(UploadReceipt::id)
                .contains(expired.id())
                .doesNotContain(confirmed.id(), fresh.id());
        assertThat(cleanup.expireIfStale(expired.id(), NOW.minusSeconds(1800))).isTrue();
        assertThat(registry.findById(expired.id()).orElseThrow().status())
                .isEqualTo(UploadReceiptStatus.EXPIRED);
        assertThat(cleanup.expireIfStale(confirmed.id(), NOW.minusSeconds(1800))).isFalse();

        assertThat(cleanup.findExpiredWithoutMediaDeletion(10))
                .extracting(UploadReceipt::id).contains(expired.id());
        assertThat(cleanup.markMediaDeleted(expired.id(), NOW)).isTrue();
        assertThat(cleanup.findExpiredWithoutMediaDeletion(10)).extracting(UploadReceipt::id)
                .doesNotContain(expired.id());
        assertThat(cleanup.findPurgeableExpired(NOW.plusSeconds(1), 10))
                .extracting(UploadReceipt::id).contains(expired.id());
        assertThat(cleanup.deleteExpired(expired.id())).isTrue();
    }

    private UploadReceipt create(UserId owner, UploadReceiptStatus status, Instant createdAt) {
        return registry.create(new UploadReceipt(
                UUID.randomUUID(), owner, UploadPurpose.POST_IMAGE, UUID.randomUUID(),
                "image/jpeg", "jpg", status, createdAt.plusSeconds(900), createdAt,
                status == UploadReceiptStatus.CONFIRMED ? createdAt : null));
    }
}
