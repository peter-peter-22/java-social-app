package com.example.social.registry;

import com.example.social.contract.media.UploadKey;
import com.example.social.contract.media.UploadPurpose;
import com.example.social.contract.media.UploadReceipt;
import com.example.social.contract.media.UploadReceiptStatus;
import com.example.social.contract.user.UserId;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.SuperBuilder;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.UUID;

/** The {@code upload_receipt} row: one issued media permission and its single-use confirmation. */
@Getter
@Entity
@NoArgsConstructor
@SuperBuilder
@Table(name = "upload_receipt")
public class UploadReceiptEntity {
    @Id
    private UUID id;
    @Column(name = "owner_id", nullable = false)
    private UUID ownerId;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private UploadPurpose purpose;
    @Column(name = "media_permission_id", nullable = false, unique = true)
    private UUID mediaPermissionId;
    @Column(name = "upload_key", nullable = false, unique = true, length = 100)
    private String uploadKey;
    @Column(name = "source_content_type", nullable = false, length = 127)
    private String sourceContentType;
    @Column(name = "source_extension", nullable = false, length = 20)
    private String sourceExtension;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private UploadReceiptStatus status;
    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
    @Column(name = "confirmed_at")
    private @Nullable Instant confirmedAt;

    public static UploadReceiptEntity from(UploadReceipt receipt) {
        return UploadReceiptEntity.builder()
                .id(receipt.id())
                .ownerId(receipt.ownerId().value())
                .purpose(receipt.purpose())
                .mediaPermissionId(receipt.mediaPermissionId())
                .uploadKey(receipt.uploadKey().value())
                .sourceContentType(receipt.sourceContentType())
                .sourceExtension(receipt.sourceExtension())
                .status(receipt.status())
                .expiresAt(receipt.expiresAt())
                .createdAt(receipt.createdAt())
                .confirmedAt(receipt.confirmedAt())
                .build();
    }

    public UploadReceipt toModel() {
        return new UploadReceipt(
                id,
                new UserId(ownerId),
                purpose,
                mediaPermissionId,
                new UploadKey(uploadKey),
                sourceContentType,
                sourceExtension,
                status,
                expiresAt,
                createdAt,
                confirmedAt);
    }
}
