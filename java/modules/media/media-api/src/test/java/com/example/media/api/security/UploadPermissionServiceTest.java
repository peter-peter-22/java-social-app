package com.example.media.api.security;

import com.example.media.contract.upload.UploadId;
import com.example.media.contract.upload.UploadPermission;
import com.example.media.contract.upload.UploadPermissionDeniedException;
import com.example.media.contract.upload.UploadPermissionExpiredException;
import com.example.media.contract.upload.UploadVisibility;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The issue-upload-permission use case: signed claims, defaults, clamping, and Ed25519 verification. */
class UploadPermissionServiceTest {
    private static final Instant NOW = Instant.parse("2026-11-25T12:00:00Z");
    private static final UploadPermissionTestKeys.Key CURRENT = UploadPermissionTestKeys.generate();
    private static final UploadPermissionProperties PROPERTIES = UploadPermissionTestKeys.issuing("k1", CURRENT);
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final UploadPermissionTokenService tokenService = new UploadPermissionTokenService(PROPERTIES, clock);
    private final UploadPermissionService service = new UploadPermissionService(PROPERTIES, tokenService, clock);

    @Test
    void issuesATokenBoundToTheRequestedConstraints() {
        var issued = service.issue(new UploadPermissionService.Request(
                "jpg", "image/jpeg", 10485760L, List.of("profile", "thumb"), "optimize",
                UploadVisibility.PRIVATE, 600L, 3, true));

        assertThat(issued.token()).startsWith("up3_").doesNotContain("=");
        assertThat(issued.permission().uploadId()).isNotNull();
        assertThat(issued.permission().extension()).isEqualTo("jpg");
        assertThat(issued.permission().contentType()).isEqualTo("image/jpeg");
        assertThat(issued.permission().maxBytes()).isEqualTo(10485760L);
        assertThat(issued.permission().eagerTransformationNames()).containsExactly("profile", "thumb");
        assertThat(issued.permission().incomingTransformationName()).isEqualTo("optimize");
        assertThat(issued.permission().visibility()).isEqualTo(UploadVisibility.PRIVATE);
        assertThat(issued.permission().expiresAt()).isEqualTo(NOW.plusSeconds(600));
        assertThat(issued.permission().maxUses()).isEqualTo(3);
        assertThat(issued.permission().webhookEnabled()).isTrue();

        assertThat(tokenService.verify(issued.token())).isEqualTo(issued.permission());
    }

    @Test
    void generatesAFreshUploadIdForEveryIssueAndTakesTheDefaults() {
        var first = service.issue(new UploadPermissionService.Request(
                "jpg", null, null, null, null, null, null, null, null));
        var second = service.issue(new UploadPermissionService.Request(
                "jpg", null, null, null, null, null, null, null, null));

        assertThat(first.permission().uploadId()).isNotNull().isNotEqualTo(second.permission().uploadId());
        assertThat(first.permission().maxUses()).isEqualTo(1);
        assertThat(first.permission().visibility()).isEqualTo(UploadVisibility.PUBLIC);
        assertThat(first.permission().expiresAt()).isEqualTo(NOW.plus(Duration.ofMinutes(10)));
        assertThat(first.permission().webhookEnabled()).isFalse();
        assertThat(tokenService.verify(first.token()).uploadId()).isEqualTo(first.permission().uploadId());
    }

    @Test
    void clampsTheTtlAndBudgetToTheConfiguredMaximums() {
        var issued = service.issue(new UploadPermissionService.Request(
                "jpg", null, null, null, null, null, 999999L, 99, false));

        assertThat(issued.permission().expiresAt()).isEqualTo(NOW.plus(Duration.ofHours(1)));
        assertThat(issued.permission().maxUses()).isEqualTo(3);
    }

    @Test
    void rejectsTamperedAndExpiredTokens() {
        var issued = service.issue(new UploadPermissionService.Request(
                "jpg", null, null, null, null, null, 60L, 1, false));

        assertThatThrownBy(() -> tokenService.verify(issued.token() + "x"))
                .isInstanceOf(UploadPermissionDeniedException.class);
        assertThatThrownBy(() -> tokenService.verify(issued.token().replace("up3_", "up2_")))
                .isInstanceOf(UploadPermissionDeniedException.class);
        var later = new UploadPermissionTokenService(PROPERTIES, Clock.fixed(NOW.plusSeconds(120), ZoneOffset.UTC));
        assertThatThrownBy(() -> later.verify(issued.token()))
                .isInstanceOf(UploadPermissionExpiredException.class);
    }

    @Test
    void verifiesThePreviousKeyOfARotation() {
        var previous = UploadPermissionTestKeys.generate();
        var oldProperties = UploadPermissionTestKeys.issuing("old", previous);
        var oldService = new UploadPermissionService(
                oldProperties, new UploadPermissionTokenService(oldProperties, clock), clock);
        var issued = oldService.issue(new UploadPermissionService.Request(
                "jpg", null, null, null, null, null, 60L, 1, false));
        var rotated = UploadPermissionTestKeys.issuing("new", CURRENT, "old", previous);

        var verified = new UploadPermissionTokenService(rotated, clock).verify(issued.token());

        assertThat(verified.uploadId()).isEqualTo(issued.permission().uploadId());
    }

    @Test
    void rejectsAnUnknownKeyIdAndASignatureByAnotherKey() {
        var unknownKid = UploadPermissionTestKeys.issuing("k9", CURRENT);
        var unknownToken = new UploadPermissionTokenService(unknownKid, clock)
                .sign(claims(UploadId.generate()));
        assertThatThrownBy(() -> tokenService.verify(unknownToken))
                .isInstanceOf(UploadPermissionDeniedException.class)
                .hasMessageContaining("unknown key");

        var foreignKey = UploadPermissionTestKeys.issuing("k1", UploadPermissionTestKeys.generate());
        var foreignToken = new UploadPermissionTokenService(foreignKey, clock).sign(claims(UploadId.generate()));
        assertThatThrownBy(() -> tokenService.verify(foreignToken))
                .isInstanceOf(UploadPermissionDeniedException.class)
                .hasMessageContaining("signature");
    }

    @Test
    void rejectsIssuanceWithoutASigningKeyButStillVerifies() {
        var verifierOnly = new UploadPermissionTokenService(
                UploadPermissionTestKeys.verifying(true, "k1", CURRENT, null, null), clock);
        var issuer = new UploadPermissionService(
                UploadPermissionTestKeys.verifying(true, "k1", CURRENT, null, null), verifierOnly, clock);

        assertThatThrownBy(() -> issuer.issue(new UploadPermissionService.Request(
                "jpg", null, null, null, null, null, 60L, 1, false)))
                .isInstanceOf(IllegalStateException.class);
        assertThat(verifierOnly.verify(tokenService.sign(claims(UploadId.generate()))).uploadId()).isNotNull();
    }

    @Test
    void rejectsInvalidIssuanceInputs() {
        assertThatThrownBy(() -> service.issue(new UploadPermissionService.Request(
                null, null, null, null, null, null, null, null, null)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.issue(new UploadPermissionService.Request(
                "jpg", null, 0L, null, null, null, null, null, null)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.issue(new UploadPermissionService.Request(
                "jpg", null, null, List.of("profile"), "profile", null, null, null, null)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.issue(new UploadPermissionService.Request(
                "jpg", null, null, null, null, null, 0L, null, null)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.issue(new UploadPermissionService.Request(
                "jpg", null, null, null, null, null, null, 0, null)))
                .isInstanceOf(IllegalArgumentException.class);
    }


    private static UploadPermission claims(UploadId uploadId) {
        return new UploadPermission(
                uploadId, "jpg", null, null, List.of(), null,
                UploadVisibility.PUBLIC, NOW.plus(Duration.ofMinutes(10)), 1, false);
    }
}
