package com.example.social.api.post;

import com.example.social.api.media.MediaAttachmentRejectedException;
import com.example.social.api.media.MediaConfirmation;
import com.example.social.api.user.UserDetails;
import com.example.social.contract.media.UploadPurpose;
import com.example.social.contract.post.OriginalPost;
import com.example.social.contract.post.Post;
import com.example.social.contract.post.PostId;
import com.example.social.contract.post.PostVisibility;
import com.example.social.contract.port.MediaAttachmentRegistry;
import com.example.social.contract.port.PostRegistry;
import com.example.social.contract.port.UserRegistry;
import com.example.social.contract.user.UserId;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * The create-post use case: mints a public original post owned by the caller, confirms any supplied
 * upload receipts, and composes its public author and attachment snapshots. Remote media checks run
 * before the database transaction; the post, receipt confirmations, snapshots, and edges commit
 * together.
 */
@Service
@RequiredArgsConstructor
@NullMarked
public class CreatePost {
    public static final int MAX_ATTACHMENTS = 4;
    private static final Set<UploadPurpose> ALLOWED_ATTACHMENTS =
            Set.of(UploadPurpose.POST_IMAGE, UploadPurpose.POST_VIDEO);

    private final PostRegistry posts;
    private final UserRegistry users;
    private final MediaAttachmentRegistry attachments;
    private final MediaConfirmation mediaConfirmation;
    private final TransactionTemplate transactions;
    private final Clock clock;

    public PostDetails create(UserId authorId, String text) {
        return create(authorId, text, List.of());
    }

    public PostDetails create(UserId authorId, String text, List<UUID> attachmentReceiptIds) {
        if (attachmentReceiptIds.size() > MAX_ATTACHMENTS)
            throw new MediaAttachmentRejectedException(
                    "a post can have at most " + MAX_ATTACHMENTS + " attachments");
        var prepared = mediaConfirmation.prepare(authorId, attachmentReceiptIds, ALLOWED_ATTACHMENTS);
        var details = transactions.execute(_ -> {
            var author = users.findUserById(authorId)
                    .orElseThrow(() -> new IllegalStateException(
                            "author profile is missing: " + authorId.value()));
            Post post = posts.createPost(
                    new OriginalPost(PostId.generate(), authorId, text, PostVisibility.PUBLIC, clock.instant()));
            mediaConfirmation.confirm(prepared);
            attachments.attachToPost(post.id(), prepared.stream()
                    .map(attachment -> attachment.attachment().uploadKey())
                    .toList());
            return new PostDetails(post, new UserDetails(author, attachments.findProfileMedia(authorId)),
                    prepared.stream()
                            .map(MediaConfirmation.PreparedAttachment::attachment)
                            .toList());
        });
        return Objects.requireNonNull(details, "create post transaction returned no result");
    }
}
