package com.example.social.api.media;

import com.example.media.client.MediaAdminClient;
import com.example.media.contract.manifest.ManifestAsset;
import com.example.media.contract.manifest.ManifestOriginal;
import com.example.media.contract.manifest.UploadManifest;
import com.example.media.contract.upload.UploadId;
import com.example.social.contract.media.DisplayFormat;
import com.example.social.contract.media.ImageMetadata;
import com.example.social.contract.media.MediaAsset;
import com.example.social.contract.media.MediaAttachment;
import com.example.social.contract.media.MediaDeliveryProtocol;
import com.example.social.contract.media.MediaMetadata;
import com.example.social.contract.media.MediaVariant;
import com.example.social.contract.media.TransformationReference;
import com.example.social.contract.media.UploadPurpose;
import com.example.social.contract.media.UploadReceipt;
import com.example.social.contract.media.UploadReceiptStatus;
import com.example.social.contract.media.VideoMetadata;
import com.example.social.contract.port.MediaAttachmentRegistry;
import com.example.social.contract.port.UploadReceiptRegistry;
import com.example.social.contract.user.UserId;
import com.example.observability.MdcContext;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NullMarked;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.time.Clock;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * The shared attachment-confirmation boundary. It first validates social receipts and reads the
 * finalized media manifests over HTTP; only then does the caller's transaction confirm the receipt
 * and persist the immutable snapshot. No client-supplied version, variant, or metadata is trusted.
 */
@Slf4j
@Service
@RequiredArgsConstructor
@NullMarked
public class MediaConfirmation {
    private final UploadReceiptRegistry receipts;
    private final MediaAttachmentRegistry attachments;
    private final MediaAdminClient media;
    private final Clock clock;
    private final SocialUploadMetrics metrics;
    private final ObservationRegistry observations;

    public record PreparedAttachment(UUID receiptId, UploadPurpose purpose, MediaAttachment attachment) {
    }

    public List<PreparedAttachment> prepare(
            UserId ownerId, List<UUID> receiptIds, Set<UploadPurpose> allowedPurposes) {
        var observation = Observation.createNotStarted("social.upload.confirm.prepare", observations)
                .highCardinalityKeyValue("user.id", ownerId.value().toString());
        return observation.observe(() -> {
            try (var ignored = MdcContext.with("user.id", ownerId.value().toString())) {
                return prepareInternal(ownerId, receiptIds, allowedPurposes);
            }
        });
    }

    private List<PreparedAttachment> prepareInternal(
            UserId ownerId, List<UUID> receiptIds, Set<UploadPurpose> allowedPurposes) {
        if (new HashSet<>(receiptIds).size() != receiptIds.size())
            throw new MediaAttachmentRejectedException("an upload receipt may be used only once per request");
        var prepared = new ArrayList<PreparedAttachment>(receiptIds.size());
        for (var receiptId : receiptIds) {
            var receipt = receipts.findById(receiptId)
                    .orElseThrow(() -> new MediaReceiptNotFoundException("unknown upload receipt: " + receiptId));
            prepared.add(prepare(ownerId, receipt, allowedPurposes));
        }
        return List.copyOf(prepared);
    }

    public void confirm(List<PreparedAttachment> prepared) {
        var observation = Observation.createNotStarted("social.upload.confirm", observations);
        observation.observe(() -> {
            var confirmedAt = clock.instant();
            for (var attachment : prepared) {
                var purposeTag = attachment.purpose().name().toLowerCase(Locale.ROOT);
                try (var ignored = MdcContext.with(Map.of(
                        "receipt.id", attachment.receiptId().toString(),
                        "upload.id", attachment.attachment().uploadId().toString(),
                        "upload.purpose", purposeTag))) {
                    attachments.confirmAndCreate(
                            attachment.receiptId(), attachment.attachment(), confirmedAt);
                    metrics.receiptConfirmed(attachment.purpose());
                    log.info("Media attachment confirmed uploadId={} receiptId={} purpose={}",
                            attachment.attachment().uploadId(), attachment.receiptId(), purposeTag);
                }
            }
        });
    }

    private PreparedAttachment prepare(
            UserId ownerId, UploadReceipt receipt, Set<UploadPurpose> allowedPurposes) {
        if (!receipt.ownerId().equals(ownerId))
            throw new MediaReceiptNotFoundException("unknown upload receipt: " + receipt.id());
        if (!allowedPurposes.contains(receipt.purpose()))
            throw new MediaAttachmentRejectedException(
                    "the upload receipt purpose cannot be attached here: " + receipt.purpose());
        if (receipt.status() != UploadReceiptStatus.ISSUED
                && receipt.status() != UploadReceiptStatus.READY)
            throw new MediaUploadConflictException(
                    "the upload receipt cannot be confirmed in status " + receipt.status() + ": " + receipt.id());

        var manifest = readManifest(receipt.uploadId());
        validateManifest(receipt, manifest);
        return new PreparedAttachment(receipt.id(), receipt.purpose(), map(receipt, manifest));
    }

    private UploadManifest readManifest(UUID uploadId) {
        try {
            var manifest = media.readUploadManifest(new UploadId(uploadId));
            if (manifest == null)
                throw new MediaServiceUnavailableException(
                        "the media service returned an empty upload manifest", null);
            return manifest;
        } catch (RestClientResponseException e) {
            if (e.getStatusCode().value() == 404)
                throw new MediaUploadConflictException(
                        "the media upload is missing, pending, failed, or not ready", e);
            throw new MediaServiceUnavailableException("the media service could not serve the manifest", e);
        } catch (RestClientException e) {
            throw new MediaServiceUnavailableException("the media service is unavailable", e);
        }
    }

    private static void validateManifest(UploadReceipt receipt, UploadManifest manifest) {
        if (!receipt.uploadId().equals(manifest.uploadId().value()))
            throw new MediaAttachmentRejectedException("the media manifest names a different upload");
        if (manifest.visibility() != com.example.media.contract.upload.UploadVisibility.PUBLIC)
            throw new MediaAttachmentRejectedException("private uploads are not supported as attachments");

        var policy = UploadPolicies.forPurpose(receipt.purpose());
        validateAsset(manifest.original().asset(), policy);
        for (var variant : manifest.variants())
            validateAsset(variant.asset(), policy);
    }

    private static void validateAsset(ManifestAsset asset, UploadPolicy policy) {
        if (switch (asset.deliveryProtocol()) {
            case IMAGE -> policy.mediaKind() != UploadPolicy.MediaKind.IMAGE;
            case VIDEO, HLS_CMAF -> policy.mediaKind() != UploadPolicy.MediaKind.VIDEO;
            case RAW -> true;
        }) {
            throw new MediaAttachmentRejectedException(
                    "the media protocol does not match the upload purpose: " + asset.deliveryProtocol());
        }
        if ((asset.image() == null) == (asset.video() == null))
            throw new MediaAttachmentRejectedException("the media asset has incomplete metadata");
        if (asset.extension() == null || asset.extension().isBlank())
            throw new MediaAttachmentRejectedException("the media asset has no display extension");
    }

    private static MediaAttachment map(UploadReceipt receipt, UploadManifest manifest) {
        var policy = UploadPolicies.forPurpose(receipt.purpose());
        var displayFormat = receipt.purpose() == UploadPurpose.POST_VIDEO
                && "image/gif".equals(receipt.sourceContentType().toLowerCase(Locale.ROOT))
                ? DisplayFormat.GIF
                : policy.displayFormat();
        ManifestOriginal original = manifest.original();
        var source = original.sourceTransformationName() == null
                ? null
                : new TransformationReference(
                        original.sourceTransformationName(), original.sourceTransformationVersionId());
        var variants = manifest.variants().stream()
                .map(variant -> new MediaVariant(
                        variant.transformationName(),
                        variant.transformationVersionId(),
                        asset(variant.asset())))
                .toList();
        return new MediaAttachment(
                receipt.uploadId(), displayFormat, asset(original.asset()), source, variants);
    }

    private static MediaAsset asset(ManifestAsset asset) {
        var protocol = switch (asset.deliveryProtocol()) {
            case IMAGE -> MediaDeliveryProtocol.IMAGE;
            case VIDEO -> MediaDeliveryProtocol.VIDEO;
            case HLS_CMAF -> MediaDeliveryProtocol.HLS_CMAF;
            case RAW -> throw new MediaAttachmentRejectedException("RAW uploads cannot be displayed");
        };
        MediaMetadata metadata;
        if (asset.image() != null) {
            metadata = new ImageMetadata(asset.image().width(), asset.image().height());
        } else if (asset.video() != null) {
            metadata = new VideoMetadata(
                    asset.video().width(), asset.video().height(), asset.video().durationMs());
        } else {
            throw new MediaAttachmentRejectedException("the media asset has no metadata");
        }
        return new MediaAsset(
                asset.version(), protocol, asset.contentType(), asset.extension(), metadata);
    }
}
