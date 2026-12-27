package com.example.social.registry;

import com.example.cockroach_db.CockroachIntegrationTest;
import com.example.social.contract.media.DisplayFormat;
import com.example.social.contract.media.ImageMetadata;
import com.example.social.contract.media.MediaAsset;
import com.example.social.contract.media.MediaAttachment;
import com.example.social.contract.media.MediaDeliveryProtocol;
import com.example.social.contract.media.MediaVariant;
import com.example.social.contract.media.TransformationReference;
import com.example.social.contract.media.UploadPurpose;
import com.example.social.contract.media.UploadReceipt;
import com.example.social.contract.media.UploadReceiptStatus;
import com.example.social.contract.port.MediaAttachmentRegistry;
import com.example.social.contract.port.PostRegistry;
import com.example.social.contract.port.UploadReceiptRegistry;
import com.example.social.contract.port.UserRegistry;
import com.example.social.contract.post.OriginalPost;
import com.example.social.contract.post.PostId;
import com.example.social.contract.post.PostVisibility;
import com.example.social.contract.user.User;
import com.example.social.contract.user.UserHandle;
import com.example.social.contract.user.UserId;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@Transactional
class MediaAttachmentRegistryIT extends CockroachIntegrationTest {

    @Autowired
    private UploadReceiptRegistry receipts;
    @Autowired
    private MediaAttachmentRegistry attachments;
    @Autowired
    private UserRegistry users;
    @Autowired
    private PostRegistry posts;
    @Autowired
    private SocialUserStore accounts;

    @Test
    void confirmsAReceiptAndStoresTheHistoricalAttachmentSnapshot() {
        var user = createUser("media@example.com", "media_user");
        var uploadId = UUID.randomUUID();
        var receipt = issue(user.id(), uploadId, UploadPurpose.POST_IMAGE);

        attachments.confirmAndCreate(receipt.id(), attachment(uploadId), Instant.now());

        assertThat(receipts.findById(receipt.id()).orElseThrow().status())
                .isEqualTo(UploadReceiptStatus.CONFIRMED);
        assertThat(receipts.findByUploadId(uploadId).orElseThrow().id()).isEqualTo(receipt.id());
        assertThat(attachments.findAttachment(uploadId)).contains(attachment(uploadId));
    }

    @Test
    void keepsPostAttachmentsOrderedAndSetsProfileMedia() {
        var user = createUser("ordered@example.com", "ordered_user");
        var firstId = UUID.randomUUID();
        var secondId = UUID.randomUUID();
        var first = issue(user.id(), firstId, UploadPurpose.POST_IMAGE);
        var second = issue(user.id(), secondId, UploadPurpose.POST_IMAGE);
        attachments.confirmAndCreate(first.id(), attachment(firstId), Instant.now());
        attachments.confirmAndCreate(second.id(), attachment(secondId), Instant.now());
        var post = posts.createPost(new OriginalPost(
                PostId.generate(), user.id(), "media", PostVisibility.PUBLIC, Instant.now()));

        attachments.attachToPost(post.id(), List.of(secondId, firstId));

        assertThat(attachments.findPostAttachments(post.id()))
                .extracting(MediaAttachment::uploadId)
                .containsExactly(secondId, firstId);

        var bannerId = UUID.randomUUID();
        var banner = issue(user.id(), bannerId, UploadPurpose.PROFILE_BANNER);
        attachments.confirmAndCreate(banner.id(), attachment(bannerId), Instant.now());
        attachments.setProfileMedia(
                user.id(), UploadPurpose.PROFILE_BANNER, bannerId);

        assertThat(attachments.findProfileMedia(user.id()).profileBanner()).isEqualTo(attachment(bannerId));
        assertThat(attachments.findProfileMedia(user.id()).profilePicture()).isNull();
    }

    private User createUser(String email, String handle) {
        var account = accounts.create(email, "hash");
        return users.createUser(new User(
                new UserId(account.getId()), "Media User", new UserHandle(handle), null));
    }

    private UploadReceipt issue(UserId owner, UUID uploadId, UploadPurpose purpose) {
        return receipts.create(new UploadReceipt(
                UUID.randomUUID(),
                owner,
                purpose,
                uploadId,
                "image/jpeg",
                "jpg",
                UploadReceiptStatus.ISSUED,
                Instant.now().plusSeconds(900),
                Instant.now(),
                null));
    }

    private static MediaAttachment attachment(UUID uploadId) {
        return new MediaAttachment(
                uploadId,
                DisplayFormat.IMAGE,
                new MediaAsset(
                        "1790000000123", MediaDeliveryProtocol.IMAGE, "image/webp", "webp",
                        new ImageMetadata(1200, 800)),
                new TransformationReference(
                        "post-image-original", "11111111-1111-1111-1111-111111111111"),
                List.of(new MediaVariant(
                        "post-image-thumb",
                        "22222222-2222-2222-2222-222222222222",
                        new MediaAsset(
                                "1790000000124", MediaDeliveryProtocol.IMAGE, "image/webp", "webp",
                                new ImageMetadata(320, 240)))));
    }
}
