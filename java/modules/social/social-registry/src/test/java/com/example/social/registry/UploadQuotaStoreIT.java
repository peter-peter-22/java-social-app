package com.example.social.registry;

import com.example.cockroach_db.CockroachIntegrationTest;
import com.example.social.contract.media.UploadPurpose;
import com.example.social.contract.media.UploadQuotaExceededException;
import com.example.social.contract.media.UploadReceipt;
import com.example.social.contract.media.UploadReceiptStatus;
import com.example.social.contract.port.UploadQuotaStore;
import com.example.social.contract.user.UserId;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@Transactional
class UploadQuotaStoreIT extends CockroachIntegrationTest {
    private static final Instant NOW = Instant.parse("2026-12-27T12:00:00Z");
    private static final Duration WINDOW = Duration.ofMinutes(15);

    @Autowired
    SocialUserStore users;

    @Autowired
    UploadQuotaStore quotas;

    @Test
    void enforcesThePerPurposeAndPerUserSlidingWindows() {
        var owner = new UserId(users.create("quota@example.com", "hash").getId());

        quotas.createWithinQuota(receipt(owner, UploadPurpose.POST_IMAGE, NOW), NOW, WINDOW, 2, 3);
        quotas.createWithinQuota(receipt(owner, UploadPurpose.POST_IMAGE, NOW.plusSeconds(1)), NOW.plusSeconds(1), WINDOW, 2, 3);

        assertThatThrownBy(() -> quotas.createWithinQuota(
                receipt(owner, UploadPurpose.POST_IMAGE, NOW.plusSeconds(2)), NOW.plusSeconds(2), WINDOW, 2, 3))
                .isInstanceOf(UploadQuotaExceededException.class);
        assertThat(quotas.retryAtIfExceeded(owner, UploadPurpose.POST_IMAGE, NOW.minus(WINDOW), WINDOW, 2, 3))
                .contains(NOW.plus(WINDOW));

        quotas.createWithinQuota(receipt(owner, UploadPurpose.PROFILE_PICTURE, NOW.plusSeconds(3)),
                NOW.plusSeconds(3), WINDOW, 2, 3);
        assertThatThrownBy(() -> quotas.createWithinQuota(
                receipt(owner, UploadPurpose.PROFILE_PICTURE, NOW.plusSeconds(4)),
                NOW.plusSeconds(4), WINDOW, 2, 3))
                .isInstanceOf(UploadQuotaExceededException.class);

        // After the old issuances leave the window, the next request fits again.
        var later = NOW.plus(WINDOW).plusSeconds(10);
        quotas.createWithinQuota(receipt(owner, UploadPurpose.POST_IMAGE, later), later, WINDOW, 2, 3);
        assertThat(quotas.retryAtIfExceeded(owner, UploadPurpose.POST_IMAGE, later.minus(WINDOW), WINDOW, 2, 3))
                .isEmpty();
    }

    private static UploadReceipt receipt(UserId owner, UploadPurpose purpose, Instant createdAt) {
        return new UploadReceipt(
                UUID.randomUUID(), owner, purpose, UUID.randomUUID(), "image/jpeg", "jpg",
                UploadReceiptStatus.ISSUED, createdAt.plus(WINDOW), createdAt, null);
    }
}
