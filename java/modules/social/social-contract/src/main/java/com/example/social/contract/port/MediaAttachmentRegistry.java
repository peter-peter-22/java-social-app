package com.example.social.contract.port;

import com.example.social.contract.media.MediaAttachment;
import com.example.social.contract.media.ProfileMedia;
import com.example.social.contract.media.UploadKey;
import com.example.social.contract.media.UploadPurpose;
import com.example.social.contract.post.PostId;
import com.example.social.contract.user.UserId;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * The social media snapshots. Each method is one operation that joins the caller's transaction;
 * the application service owns the transaction boundary and queries media over HTTP before it
 * writes.
 */
public interface MediaAttachmentRegistry {

    /**
     * Confirms the issued receipt and inserts the immutable attachment snapshot in the caller's
     * transaction. Confirmation is conditional: a receipt that is no longer ISSUED fails and
     * nothing is written.
     */
    void confirmAndCreate(UUID receiptId, MediaAttachment attachment, java.time.Instant confirmedAt);

    Optional<MediaAttachment> findAttachment(UploadKey uploadKey);

    /** The ordered attachments of a post. */
    List<MediaAttachment> findPostAttachments(PostId postId);

    /** Inserts the ordered post edges for already confirmed attachments. */
    void attachToPost(PostId postId, List<UploadKey> uploadKeys);

    /** The current profile picture and banner of a user. */
    ProfileMedia findProfileMedia(UserId userId);

    /** Sets or clears the one profile slot selected by the purpose. */
    void setProfileMedia(UserId userId, UploadPurpose purpose, @Nullable UploadKey attachment);
}
