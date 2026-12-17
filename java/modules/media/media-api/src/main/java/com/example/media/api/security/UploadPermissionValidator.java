package com.example.media.api.security;

import com.example.media.contract.upload.UploadPermission;
import com.example.media.contract.upload.UploadPermissionDeniedException;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Objects;

/**
 * The upload use case's permission check: verifies the stateless token, validates its claims
 * against the upload, and reserves one regional use.
 *
 * <p>A request that does not match the claims is denied without spending a use; a request that
 * passes consumes one use and uploads under the permission's key and visibility. A request without
 * a token is allowed only when {@code media.upload-permission.required} is false.</p>
 */
@Service
@RequiredArgsConstructor
@NullMarked
public class UploadPermissionValidator {
    private final UploadPermissionTokenService tokenService;
    private final UploadPermissionUsageStore usageStore;
    private final UploadPermissionProperties properties;
    private final Clock clock;

    /**
     * Verifies the token against the upload and reserves one use of the permission.
     *
     * @return the verified permission, or null when no token is presented and none is required
     */
    public @Nullable UploadPermission consume(@Nullable String token, Constraints constraints) {
        if (token == null) {
            if (properties.required())
                throw new UploadPermissionDeniedException("an upload permission is required");
            return null;
        }
        var permission = tokenService.verify(token);
        validate(permission, constraints);
        var ttl = Duration.between(clock.instant(), permission.expiresAt()).plus(properties.clockSkew());
        usageStore.consume(permission.id(), permission.maxUses(), ttl);
        return permission;
    }

    private static void validate(UploadPermission permission, Constraints constraints) {
        if (constraints.uploadKey() != null
                && !permission.uploadKey().value().equals(constraints.uploadKey()))
            throw denied("the upload key", constraints.uploadKey(), permission.uploadKey().value());
        if (!permission.extension().equals(constraints.extension()))
            throw denied("the extension", constraints.extension(), permission.extension());
        if (permission.contentType() != null && !permission.contentType().equals(constraints.contentType()))
            throw denied("the content type", constraints.contentType(), permission.contentType());
        if (permission.maxBytes() != null && constraints.bytes() > permission.maxBytes())
            throw new UploadPermissionDeniedException(
                    "the uploaded file is larger than the permission allows: "
                            + constraints.bytes() + " > " + permission.maxBytes());
        if (!permission.eagerTransformationNames().equals(constraints.eagerTransformationNames()))
            throw denied("the eager transformations", constraints.eagerTransformationNames(),
                    permission.eagerTransformationNames());
        if (!Objects.equals(permission.incomingTransformationName(), constraints.incomingTransformationName()))
            throw denied("the incoming transformation", constraints.incomingTransformationName(),
                    permission.incomingTransformationName());
    }

    private static UploadPermissionDeniedException denied(
            String what, @Nullable Object requested, @Nullable Object allowed) {
        return new UploadPermissionDeniedException(
                "%s does not match the upload permission: requested %s, permitted %s"
                        .formatted(what, requested, allowed));
    }

    /** The upload values the signed permission must match. */
    public record Constraints(
            @Nullable String uploadKey,
            String extension,
            String contentType,
            long bytes,
            List<String> eagerTransformationNames,
            @Nullable String incomingTransformationName
    ) {
        public Constraints {
            Objects.requireNonNull(extension, "extension");
            Objects.requireNonNull(contentType, "contentType");
            Objects.requireNonNull(eagerTransformationNames, "eagerTransformationNames");
            eagerTransformationNames = List.copyOf(eagerTransformationNames);
        }
    }
}
