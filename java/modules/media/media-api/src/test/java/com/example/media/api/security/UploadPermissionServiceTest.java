package com.example.media.api.security;

import com.example.media.contract.upload.UploadVisibility;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The issue-upload-permission use case: signed claims, defaults, clamping, and token verification. */
class UploadPermissionServiceTest {
    private static final Instant NOW = Instant.parse("2026-11-25T12:00:00Z");
    private static final String SECRET = "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=";
    private static final UploadPermissionProperties PROPERTIES = new UploadPermissionProperties(
            true, Duration.ofMinutes(10), Duration.ofHours(1), 1, 3,
            SECRET, "k1", null, null, Duration.ofSeconds(5));
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final UploadPermissionTokenService tokenService = new UploadPermissionTokenService(PROPERTIES, clock);
    private final UploadPermissionService service = new UploadPermissionService(PROPERTIES, tokenService, clock);

    @Test
    void issuesATokenBoundToTheRequestedConstraints() {
        var issued = service.issue(new UploadPermissionService.Request(
                "cover_123", "jpg", "image/jpeg", 10485760L, List.of("profile", "thumb"), "optimize",
                UploadVisibility.PRIVATE, 600L, 3, true));

        assertThat(issued.token()).startsWith("up2_").doesNotContain("=");
        assertThat(issued.permission().id().value()).isNotNull();
        assertThat(issued.permission().uploadKey().value()).isEqualTo("cover_123");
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
    void generatesAUrlSafeUploadKeyWhenTheRequestOmittedIt() {
        var issued = service.issue(new UploadPermissionService.Request(
                null, "jpg", null, null, null, null, null, null, null, null));

        assertThat(issued.permission().uploadKey().value()).isNotBlank().doesNotContain("=");
        assertThat(issued.permission().maxUses()).isEqualTo(1);
        assertThat(issued.permission().visibility()).isEqualTo(UploadVisibility.PUBLIC);
        assertThat(issued.permission().expiresAt()).isEqualTo(NOW.plus(Duration.ofMinutes(10)));
    }

    @Test
    void clampsTheTtlAndBudgetToTheConfiguredMaximums() {
        var issued = service.issue(new UploadPermissionService.Request(
                "cover", "jpg", null, null, null, null, null, 999999L, 99, false));

        assertThat(issued.permission().expiresAt()).isEqualTo(NOW.plus(Duration.ofHours(1)));
        assertThat(issued.permission().maxUses()).isEqualTo(3);
    }

    @Test
    void rejectsTamperedAndExpiredTokens() {
        var issued = service.issue(new UploadPermissionService.Request(
                "cover", "jpg", null, null, null, null, null, 60L, 1, false));

        assertThatThrownBy(() -> tokenService.verify(issued.token() + "x"))
                .isInstanceOf(com.example.media.contract.upload.UploadPermissionDeniedException.class);
        var later = new UploadPermissionTokenService(PROPERTIES, Clock.fixed(NOW.plusSeconds(120), ZoneOffset.UTC));
        assertThatThrownBy(() -> later.verify(issued.token()))
                .isInstanceOf(com.example.media.contract.upload.UploadPermissionExpiredException.class);
    }

    @Test
    void verifiesThePreviousKeyOfARotation() {
        var previousSecret = "YWJjZGVmZ2hpamtsbW5vcHFyc3R1dnd4eXowMTIzNDU2Nzg=";
        var oldProperties = new UploadPermissionProperties(
                true, Duration.ofMinutes(10), Duration.ofHours(1), 1, 3,
                previousSecret, "old", null, null, Duration.ofSeconds(5));
        var oldService = new UploadPermissionService(
                oldProperties, new UploadPermissionTokenService(oldProperties, clock), clock);
        var issued = oldService.issue(new UploadPermissionService.Request(
                "cover", "jpg", null, null, null, null, null, 60L, 1, false));
        var rotated = new UploadPermissionProperties(
                true, Duration.ofMinutes(10), Duration.ofHours(1), 1, 3,
                SECRET, "new", "old", previousSecret, Duration.ofSeconds(5));

        var verified = new UploadPermissionTokenService(rotated, clock).verify(issued.token());

        assertThat(verified.id()).isEqualTo(issued.permission().id());
    }

    @Test
    void rejectsInvalidIssuanceInputs() {
        assertThatThrownBy(() -> service.issue(new UploadPermissionService.Request(
                "cover", null, null, null, null, null, null, null, null, null)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.issue(new UploadPermissionService.Request(
                "cover", "jpg", null, 0L, null, null, null, null, null, null)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.issue(new UploadPermissionService.Request(
                "cover", "jpg", null, null, List.of("profile"), "profile", null, null, null, null)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.issue(new UploadPermissionService.Request(
                "cover", "jpg", null, null, null, null, null, 0L, null, null)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.issue(new UploadPermissionService.Request(
                "cover", "jpg", null, null, null, null, null, null, 0, null)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
