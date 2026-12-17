package com.example.media.contract.upload;

import com.example.media.contract.asset.AssetId;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class UploadPermissionTest {

    private static final Instant NOW = Instant.parse("2026-01-01T12:00:00Z");
    private static final UploadKey KEY = new UploadKey("cover");

    @Test
    void anUnexpiredPermissionIsUsable() {
        var permission = permission(NOW.plusSeconds(600));

        assertThat(permission.isUnexpiredAt(NOW)).isTrue();
        assertThat(permission.isUnexpiredAt(NOW.plusSeconds(600))).isFalse();
    }

    @Test
    void copyOfTheTransformationNamesIsDefensive() {
        var names = new ArrayList<>(List.of("profile"));
        var permission = new UploadPermission(
                new UploadPermissionId(UUID.randomUUID()), KEY, "jpg", "image/jpeg", 1024L,
                names, null, UploadVisibility.PUBLIC, NOW.plusSeconds(600), 1, false);

        names.add("thumb");

        assertThat(permission.eagerTransformationNames()).containsExactly("profile");
        assertThatThrownBy(() -> permission.eagerTransformationNames().add("thumb"))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void rejectsNonPositiveBudgetsAndSizes() {
        assertThatThrownBy(() -> new UploadPermission(
                new UploadPermissionId(UUID.randomUUID()), KEY, "jpg", null, 1024L,
                List.of(), null, UploadVisibility.PUBLIC, NOW, 0, false))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new UploadPermission(
                new UploadPermissionId(UUID.randomUUID()), KEY, "jpg", null, 0L,
                List.of(), null, UploadVisibility.PUBLIC, NOW, 1, false))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsABlankExtension() {
        assertThatThrownBy(() -> new UploadPermission(
                new UploadPermissionId(UUID.randomUUID()), KEY, " ", null, 1024L,
                List.of(), null, UploadVisibility.PUBLIC, NOW, 1, false))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void requiresAVisibility() {
        assertThatThrownBy(() -> new NewUpload(KEY, AssetId.generate(), null, null))
                .isInstanceOf(NullPointerException.class);
    }

    private static UploadPermission permission(Instant expiresAt) {
        return new UploadPermission(
                new UploadPermissionId(UUID.randomUUID()), KEY, "jpg", "image/jpeg", 1024L,
                List.of("profile"), null, UploadVisibility.PUBLIC, expiresAt, 1, false);
    }
}
