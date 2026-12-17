package com.example.media.api.security;

import com.example.media.contract.upload.UploadKey;
import com.example.media.contract.upload.UploadPermission;
import com.example.media.contract.upload.UploadPermissionDeniedException;
import com.example.media.contract.upload.UploadPermissionExhaustedException;
import com.example.media.contract.upload.UploadPermissionExpiredException;
import com.example.media.contract.upload.UploadPermissionId;
import com.example.media.contract.upload.UploadVisibility;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The upload use case's permission check: verify claims, then reserve one regional use. */
class UploadPermissionValidatorTest {
    private static final Instant NOW = Instant.parse("2026-11-25T12:00:00Z");
    private static final String TOKEN = "up2_token";
    private static final UploadKey KEY = new UploadKey("cover_123");
    private static final UploadPermissionId PERMISSION_ID = new UploadPermissionId(UUID.randomUUID());
    private static final UploadPermissionProperties PROPERTIES = new UploadPermissionProperties(
            true, Duration.ofMinutes(10), Duration.ofHours(1), 1, 3,
            "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=", "k1", null, null, Duration.ofSeconds(5));

    private final UploadPermissionTokenService tokenService = mock();
    private final UploadPermissionUsageStore usageStore = mock();
    private final UploadPermissionValidator validator = new UploadPermissionValidator(
            tokenService, usageStore, PROPERTIES, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void deniesAMissingPermissionWhenItIsRequired() {
        assertThatThrownBy(() -> validator.consume(null, constraints()))
                .isInstanceOf(UploadPermissionDeniedException.class);
        verify(usageStore, never()).consume(any(), any(Integer.class), any());
    }

    @Test
    void allowsAPermissionlessUploadWhenItIsNotRequired() {
        var optional = new UploadPermissionValidator(
                tokenService, usageStore,
                new UploadPermissionProperties(false, Duration.ofMinutes(10), Duration.ofHours(1), 1, 3,
                        PROPERTIES.secret(), "k1", null, null, Duration.ofSeconds(5)),
                Clock.fixed(NOW, ZoneOffset.UTC));

        assertThat(optional.consume(null, constraints())).isNull();
        verify(usageStore, never()).consume(any(), any(Integer.class), any());
    }

    @Test
    void verifiesTheTokenAndConsumesOneUseWithTokenTtl() {
        var permission = permission();
        when(tokenService.verify(TOKEN)).thenReturn(permission);

        var consumed = validator.consume(TOKEN, constraints());

        assertThat(consumed).isSameAs(permission);
        var ttl = ArgumentCaptor.forClass(Duration.class);
        verify(usageStore).consume(eq(PERMISSION_ID), eq(1), ttl.capture());
        assertThat(ttl.getValue()).isEqualTo(Duration.ofMinutes(10).plusSeconds(5));
    }

    @Test
    void doesNotSpendAUseWhenTheConstraintsDoNotMatch() {
        when(tokenService.verify(TOKEN)).thenReturn(permission());
        var mismatches = List.of(
                constraints("other_key", "jpg", "image/jpeg", 3, List.of("profile"), "optimize"),
                constraints(KEY.value(), "png", "image/jpeg", 3, List.of("profile"), "optimize"),
                constraints(KEY.value(), "jpg", "image/png", 3, List.of("profile"), "optimize"),
                constraints(KEY.value(), "jpg", "image/jpeg", 1025, List.of("profile"), "optimize"),
                constraints(KEY.value(), "jpg", "image/jpeg", 3, List.of("thumb"), "optimize"),
                constraints(KEY.value(), "jpg", "image/jpeg", 3, List.of("profile"), null),
                constraints(KEY.value(), "jpg", "image/jpeg", 3, List.of("thumb", "profile"), "optimize"));

        for (var constraints : mismatches) {
            assertThatThrownBy(() -> validator.consume(TOKEN, constraints))
                    .as("constraints %s", constraints)
                    .isInstanceOf(UploadPermissionDeniedException.class);
        }
        verify(usageStore, never()).consume(any(), any(Integer.class), any());
    }

    @Test
    void doesNotCheckConstraintsThePermissionLeavesOpen() {
        var open = permission(null, null, List.of(), null);
        when(tokenService.verify(TOKEN)).thenReturn(open);

        var consumed = validator.consume(TOKEN,
                constraints(KEY.value(), "jpg", "application/octet-stream", 4294967296L, List.of(), null));

        assertThat(consumed).isSameAs(open);
    }

    @Test
    void propagatesTokenAndUsageFailures() {
        when(tokenService.verify(TOKEN)).thenThrow(new UploadPermissionExpiredException("expired"));
        assertThatThrownBy(() -> validator.consume(TOKEN, constraints()))
                .isInstanceOf(UploadPermissionExpiredException.class);

        org.mockito.Mockito.doReturn(permission()).when(tokenService).verify(TOKEN);
        org.mockito.Mockito.doThrow(new UploadPermissionExhaustedException("no uses left"))
                .when(usageStore).consume(any(), any(Integer.class), any());
        assertThatThrownBy(() -> validator.consume(TOKEN, constraints()))
                .isInstanceOf(UploadPermissionExhaustedException.class);
    }

    private static UploadPermission permission() {
        return permission("image/jpeg", 1024L, List.of("profile"), "optimize");
    }

    private static UploadPermission permission(
            String contentType, Long maxBytes, List<String> eagerNames, String incomingName) {
        return new UploadPermission(
                PERMISSION_ID, KEY, "jpg", contentType, maxBytes, eagerNames, incomingName,
                UploadVisibility.PRIVATE, NOW.plus(Duration.ofMinutes(10)), 1, false);
    }

    private static UploadPermissionValidator.Constraints constraints() {
        return constraints(KEY.value(), "jpg", "image/jpeg", 3, List.of("profile"), "optimize");
    }

    private static UploadPermissionValidator.Constraints constraints(
            String uploadKey, String extension, String contentType, long bytes,
            List<String> eagerNames, String incomingName) {
        return new UploadPermissionValidator.Constraints(
                uploadKey, extension, contentType, bytes, eagerNames, incomingName);
    }
}
