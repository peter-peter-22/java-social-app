package com.example.media.api.security;

import com.example.media.contract.upload.UploadId;
import com.example.media.contract.upload.UploadPermission;
import com.example.media.contract.upload.UploadPermissionDeniedException;
import com.example.media.contract.upload.UploadPermissionExpiredException;
import com.example.media.contract.upload.UploadVisibility;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The upload permission token codec: the up3_ Ed25519 token shape, the versioned claims payload,
 * and the clock-skew boundary.
 */
class UploadPermissionTokenServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-01T12:00:00Z");
    private static final Duration CLOCK_SKEW = Duration.ofSeconds(5);
    private static final UploadPermissionTestKeys.Key KEY = UploadPermissionTestKeys.generate();
    private static final UploadPermissionProperties PROPERTIES = UploadPermissionTestKeys.issuing("k1", KEY);
    private static final UploadId UPLOAD_ID =
            new UploadId(java.util.UUID.fromString("11111111-1111-1111-1111-111111111111"));

    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final UploadPermissionTokenService service = new UploadPermissionTokenService(PROPERTIES, clock);

    @Test
    void roundTripsTheClaimsThroughASignedToken() {
        var permission = permission(NOW.plusSeconds(600));

        var token = service.sign(permission);

        assertThat(token).startsWith("up3_").doesNotContain("=", "+", "/");
        assertThat(token.substring(4).split("\\.", -1)).hasSize(2);
        assertThat(service.verify(token)).isEqualTo(permission);
    }

    /**
     * The claims carry the upload id and the constraints only: the payload has the fixed 12 lines of
     * version 3 (version, key id, upload id, extension, content type, max bytes, visibility, expiry,
     * max uses, webhook flag, incoming name, eager names), with no upload key and no permission id.
     */
    @Test
    void theClaimsCarryTheUploadIdAndNoUploadKeyOrPermissionId() {
        var token = service.sign(permission(NOW.plusSeconds(600)));
        var payload64 = token.substring("up3_".length(), token.indexOf('.'));
        var lines = new String(Base64.getUrlDecoder().decode(payload64), StandardCharsets.UTF_8)
                .split("\n", -1);

        assertThat(lines).hasSize(12);
        assertThat(lines[0]).isEqualTo("3");
        assertThat(new String(Base64.getUrlDecoder().decode(lines[2]), StandardCharsets.UTF_8))
                .isEqualTo(UPLOAD_ID.value().toString());
        assertThat(new String(Base64.getUrlDecoder().decode(lines[3]), StandardCharsets.UTF_8))
                .isEqualTo("jpg");
        assertThat(lines).noneMatch(line -> line.contains("up2") || line.contains("cover"));
    }

    @Test
    void rejectsATamperedPayloadOrSignature() {
        var token = service.sign(permission(NOW.plusSeconds(600)));

        assertThatThrownBy(() -> service.verify(token + "x"))
                .isInstanceOf(UploadPermissionDeniedException.class);
        assertThatThrownBy(() -> service.verify(token.substring(0, token.indexOf('.')) + "."
                + Base64.getUrlEncoder().withoutPadding().encodeToString(new byte[64])))
                .isInstanceOf(UploadPermissionDeniedException.class)
                .hasMessageContaining("signature");
    }

    @Test
    void acceptsATokenThatExpiredWithinTheClockSkewOnly() {
        var withinSkew = permission(NOW.minusSeconds(3));
        var beyondSkew = permission(NOW.minusSeconds(6));

        assertThat(service.verify(service.sign(withinSkew))).isEqualTo(withinSkew);
        assertThatThrownBy(() -> service.verify(service.sign(beyondSkew)))
                .isInstanceOf(UploadPermissionExpiredException.class);
    }

    private static UploadPermission permission(Instant expiresAt) {
        return new UploadPermission(
                UPLOAD_ID, "jpg", "image/jpeg", 10485760L, List.of("profile", "thumb"), "optimize",
                UploadVisibility.PRIVATE, expiresAt, 3, true);
    }
}
