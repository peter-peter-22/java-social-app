package com.example.social.registry;

import com.example.social.contract.media.MediaAttachment;
import com.example.social.contract.media.ProfileMedia;
import com.example.social.contract.media.UploadKey;
import com.example.social.contract.media.UploadPurpose;
import com.example.social.contract.media.UploadReceiptNotUsableException;
import com.example.social.contract.media.UploadReceiptStatus;
import com.example.social.contract.port.MediaAttachmentRegistry;
import com.example.social.contract.post.PostId;
import com.example.social.contract.user.UserId;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * The confirmed attachment snapshots and their post/profile edges. The confirmation update and the
 * snapshot insert run in the application service's transaction.
 */
@Repository
@RequiredArgsConstructor
@NullMarked
public class JpaMediaAttachmentRegistry implements MediaAttachmentRegistry {
    private final UploadReceiptCrudRepository receipts;
    private final MediaAttachmentCrudRepository attachments;
    private final MediaAttachmentVariantCrudRepository variants;
    private final PostAttachmentCrudRepository postAttachments;
    private final UserProfileCrudRepository profiles;

    @Override
    @Transactional
    public void confirmAndCreate(UUID receiptId, MediaAttachment attachment, Instant confirmedAt) {
        var confirmed = receipts.confirm(
                receiptId,
                java.util.List.of(UploadReceiptStatus.ISSUED, UploadReceiptStatus.READY),
                UploadReceiptStatus.CONFIRMED,
                confirmedAt);
        if (confirmed != 1)
            throw new UploadReceiptNotUsableException(
                    "the upload receipt is missing or already confirmed: " + receiptId);
        attachments.saveAndFlush(MediaAttachmentEntity.from(attachment, receiptId));
        variants.saveAllAndFlush(attachment.variants().stream()
                .map(variant -> MediaAttachmentVariantEntity.from(attachment.uploadKey().value(), variant))
                .toList());
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<MediaAttachment> findAttachment(UploadKey uploadKey) {
        return attachments.findById(uploadKey.value()).map(this::toModel);
    }

    @Override
    @Transactional(readOnly = true)
    public List<MediaAttachment> findPostAttachments(PostId postId) {
        return postAttachments.findAllByPostId(postId.value()).stream()
                .map(edge -> attachments.findById(edge.getUploadKey()).orElseThrow())
                .map(this::toModel)
                .toList();
    }

    @Override
    @Transactional
    public void attachToPost(PostId postId, List<UploadKey> uploadKeys) {
        for (var position = 0; position < uploadKeys.size(); position++) {
            var uploadKey = uploadKeys.get(position);
            postAttachments.saveAndFlush(
                    PostAttachmentEntity.from(postId.value(), position, uploadKey.value()));
        }
    }

    @Override
    @Transactional(readOnly = true)
    public ProfileMedia findProfileMedia(UserId userId) {
        var profile = profiles.findById(userId.value()).orElse(null);
        if (profile == null)
            return new ProfileMedia(null, null);
        return new ProfileMedia(
                attachmentOrNull(profile.getProfilePictureUploadKey()),
                attachmentOrNull(profile.getProfileBannerUploadKey()));
    }

    @Override
    @Transactional
    public void setProfileMedia(UserId userId, UploadPurpose purpose, @Nullable UploadKey attachment) {
        var profile = profiles.findById(userId.value())
                .orElseThrow(() -> new IllegalStateException("user profile is missing: " + userId.value()));
        switch (purpose) {
            case PROFILE_PICTURE -> profile.setProfilePictureUploadKey(
                    attachment == null ? null : attachment.value());
            case PROFILE_BANNER -> profile.setProfileBannerUploadKey(
                    attachment == null ? null : attachment.value());
            default -> throw new IllegalArgumentException("not profile media: " + purpose);
        }
        profiles.saveAndFlush(profile);
    }

    private @Nullable MediaAttachment attachmentOrNull(@Nullable String uploadKey) {
        return uploadKey == null ? null : attachments.findById(uploadKey).map(this::toModel).orElseThrow();
    }

    private MediaAttachment toModel(MediaAttachmentEntity attachment) {
        return attachment.toModel(variants.findAllByUploadKey(attachment.getUploadKey()));
    }
}
