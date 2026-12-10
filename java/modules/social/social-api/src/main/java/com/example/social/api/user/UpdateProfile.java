package com.example.social.api.user;

import com.example.social.api.media.MediaAttachmentRejectedException;
import com.example.social.api.media.MediaConfirmation;
import com.example.social.contract.media.UploadPurpose;
import com.example.social.contract.port.MediaAttachmentRegistry;
import com.example.social.contract.port.UserRegistry;
import com.example.social.contract.user.UserId;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * The profile-update use case: display name, picture, and banner commit together. Media checks run
 * before the transaction; only receipts explicitly set by this request are confirmed.
 */
@Service
@RequiredArgsConstructor
@NullMarked
public class UpdateProfile {
    private final UserRegistry users;
    private final MediaAttachmentRegistry attachments;
    private final MediaConfirmation mediaConfirmation;
    private final TransactionTemplate transactions;

    public enum Action {
        KEEP,
        SET,
        CLEAR
    }

    public record MediaChange(Action action, @Nullable UUID receiptId) {
    }

    public record Request(
            @Nullable String username,
            @Nullable MediaChange profilePicture,
            @Nullable MediaChange profileBanner
    ) {
    }

    public UserDetails update(UserId userId, Request request) {
        var picture = changeOrDefault(request.profilePicture(), "profilePicture");
        var banner = changeOrDefault(request.profileBanner(), "profileBanner");
        var receiptIds = new ArrayList<UUID>(2);
        if (picture.action() == Action.SET) receiptIds.add(picture.receiptId());
        if (banner.action() == Action.SET) receiptIds.add(banner.receiptId());
        if (receiptIds.size() == 2 && receiptIds.get(0).equals(receiptIds.get(1)))
            throw new MediaAttachmentRejectedException("the same receipt cannot set both profile media slots");
        var prepared = new ArrayList<MediaConfirmation.PreparedAttachment>(2);
        if (picture.action() == Action.SET)
            prepared.addAll(mediaConfirmation.prepare(
                    userId, List.of(picture.receiptId()), Set.of(UploadPurpose.PROFILE_PICTURE)));
        if (banner.action() == Action.SET)
            prepared.addAll(mediaConfirmation.prepare(
                    userId, List.of(banner.receiptId()), Set.of(UploadPurpose.PROFILE_BANNER)));
        List<MediaConfirmation.PreparedAttachment> confirmedMedia = List.copyOf(prepared);

        var details = transactions.execute(_ -> {
            var user = request.username() == null
                    ? users.findUserById(userId)
                            .orElseThrow(() -> new IllegalStateException("user profile is missing: " + userId.value()))
                    : users.updateUsername(userId, request.username());
            mediaConfirmation.confirm(confirmedMedia);
            applyProfileMedia(userId, picture, UploadPurpose.PROFILE_PICTURE, confirmedMedia);
            applyProfileMedia(userId, banner, UploadPurpose.PROFILE_BANNER, confirmedMedia);
            return new UserDetails(user, attachments.findProfileMedia(userId));
        });
        return Objects.requireNonNull(details, "update profile transaction returned no result");
    }

    private static MediaChange changeOrDefault(@Nullable MediaChange change, String field) {
        if (change == null)
            return new MediaChange(Action.KEEP, null);
        if (change.action() == null)
            throw new MediaAttachmentRejectedException(field + ".action is required");
        if (change.action() == Action.SET && change.receiptId() == null)
            throw new MediaAttachmentRejectedException(field + ".receiptId is required for SET");
        if (change.action() != Action.SET && change.receiptId() != null)
            throw new MediaAttachmentRejectedException(field + ".receiptId is only valid for SET");
        return change;
    }

    private void applyProfileMedia(
            UserId userId,
            MediaChange change,
            UploadPurpose purpose,
            List<MediaConfirmation.PreparedAttachment> prepared
    ) {
        switch (change.action()) {
            case KEEP -> {
            }
            case CLEAR -> attachments.setProfileMedia(userId, purpose, null);
            case SET -> {
                var confirmed = prepared.stream()
                        .filter(candidate -> candidate.receiptId().equals(change.receiptId()))
                        .findFirst()
                        .orElseThrow(() -> new IllegalStateException(
                                "confirmed profile media is missing: " + change.receiptId()));
                attachments.setProfileMedia(userId, purpose, confirmed.attachment().uploadKey());
            }
        }
    }
}
