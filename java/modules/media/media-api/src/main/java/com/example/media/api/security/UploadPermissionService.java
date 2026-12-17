package com.example.media.api.security;

import com.example.media.contract.upload.UploadKey;
import com.example.media.contract.upload.UploadPermission;
import com.example.media.contract.upload.UploadPermissionId;
import com.example.media.contract.upload.UploadVisibility;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

/**
 * The admin's issue-upload-permission use case: mints one stateless HMAC-signed token carrying the
 * upload constraints, expiry, use budget, and permission id. No database row is created.
 *
 * <p>The permission id is a fresh UUID returned to the caller; it identifies this issued credential
 * on receipts and webhooks. The constraints are carried in the signed token; the upload use case
 * verifies the token, validates the claims, consumes one regional use, and uses the permission's
 * upload key and visibility.</p>
 */
@Service
@RequiredArgsConstructor
@NullMarked
public class UploadPermissionService {
    private static final int GENERATED_KEY_BYTES = 16;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final UploadPermissionProperties properties;
    private final UploadPermissionTokenService tokenService;
    private final Clock clock;

    /** Issues a permission and returns it with the raw token. */
    public IssuedPermission issue(Request request) {
        var extension = requiredText(request.extension(), "the extension of an upload permission is required");
        var eagerNames = validatedEagerNames(request.eagerTransformations());
        var incomingName = validatedIncomingName(request.incomingTransformationName());
        if (incomingName != null && eagerNames.contains(incomingName))
            throw new IllegalArgumentException(
                    "the incoming transformation must not be repeated as an eager transformation: " + incomingName);
        var maxBytes = validatedMaxBytes(request.maxBytes());
        var key = request.uploadKey() == null
                ? new UploadKey(generatedUploadKey())
                : new UploadKey(requiredText(request.uploadKey(), "the upload key must not be blank"));
        var visibility = request.visibility() == null ? UploadVisibility.PUBLIC : request.visibility();
        var permission = new UploadPermission(
                new UploadPermissionId(UUID.randomUUID()),
                key,
                extension,
                request.contentType(),
                maxBytes,
                eagerNames,
                incomingName,
                visibility,
                clock.instant().plus(ttlOf(request.expiresInSeconds())),
                maxUsesOf(request.maxUses()),
                Boolean.TRUE.equals(request.webhookEnabled()));
        return new IssuedPermission(permission, tokenService.sign(permission));
    }

    private Duration ttlOf(@Nullable Long expiresInSeconds) {
        if (expiresInSeconds == null)
            return properties.defaultTtl();
        if (expiresInSeconds <= 0)
            throw new IllegalArgumentException("the permission TTL must be positive: " + expiresInSeconds);
        var requested = Duration.ofSeconds(expiresInSeconds);
        return requested.compareTo(properties.maxTtl()) > 0 ? properties.maxTtl() : requested;
    }

    private int maxUsesOf(@Nullable Integer maxUses) {
        if (maxUses == null)
            return properties.defaultMaxUses();
        if (maxUses <= 0)
            throw new IllegalArgumentException("the permission use budget must be positive: " + maxUses);
        return Math.min(maxUses, properties.maxUses());
    }

    private static String requiredText(@Nullable String value, String message) {
        if (value == null || value.isBlank())
            throw new IllegalArgumentException(message);
        return value;
    }

    private static List<String> validatedEagerNames(@Nullable List<String> eagerTransformations) {
        if (eagerTransformations == null)
            return List.of();
        if (eagerTransformations.stream().anyMatch(name -> name == null || name.isBlank()))
            throw new IllegalArgumentException("the eager transformation names must not be blank");
        if (eagerTransformations.size() != new HashSet<>(eagerTransformations).size())
            throw new IllegalArgumentException("the eager transformation names must be unique");
        return List.copyOf(eagerTransformations);
    }

    private static @Nullable String validatedIncomingName(@Nullable String incomingTransformationName) {
        if (incomingTransformationName == null)
            return null;
        return requiredText(incomingTransformationName,
                "the incoming transformation name must not be blank");
    }

    private static @Nullable Long validatedMaxBytes(@Nullable Long maxBytes) {
        if (maxBytes != null && maxBytes <= 0)
            throw new IllegalArgumentException("the maximum size must be positive: " + maxBytes);
        return maxBytes;
    }

    private static String generatedUploadKey() {
        var bytes = new byte[GENERATED_KEY_BYTES];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** An issued permission together with its raw token. */
    public record IssuedPermission(UploadPermission permission, String token) {
    }

    /**
     * The admin's issue-permission request as this use case takes it. The upload key, the TTL, the
     * use budget, the visibility, and the webhook flag are optional; nulls take defaults.
     */
    public record Request(
            @Nullable String uploadKey,
            @Nullable String extension,
            @Nullable String contentType,
            @Nullable Long maxBytes,
            @Nullable List<String> eagerTransformations,
            @Nullable String incomingTransformationName,
            @Nullable UploadVisibility visibility,
            @Nullable Long expiresInSeconds,
            @Nullable Integer maxUses,
            @Nullable Boolean webhookEnabled
    ) {
        public Request(
                @Nullable String uploadKey,
                @Nullable String extension,
                @Nullable String contentType,
                @Nullable Long maxBytes,
                @Nullable List<String> eagerTransformations,
                @Nullable String incomingTransformationName,
                @Nullable UploadVisibility visibility,
                @Nullable Long expiresInSeconds,
                @Nullable Integer maxUses
        ) {
            this(uploadKey, extension, contentType, maxBytes, eagerTransformations, incomingTransformationName,
                    visibility, expiresInSeconds, maxUses, false);
        }
    }
}
