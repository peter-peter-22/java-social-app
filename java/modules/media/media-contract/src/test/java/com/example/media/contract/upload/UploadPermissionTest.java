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
    private static final UploadId UPLOAD_ID = new UploadId(UUID.fromString("11111111-1111-1111-1111-111111111111"));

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
                UPLOAD_ID, "jpg", "image/jpeg", 1024L,
                names, null, UploadVisibility.PUBLIC, NOW.plusSeconds(600), 1, false);

        names.add("thumb");

        assertThat(permission.eagerTransformationNames()).containsExactly("profile");
        assertThatThrownBy(() -> permission.eagerTransformationNames().add("thumb"))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void rejectsNonPositiveBudgetsAndSizes() {
        assertThatThrownBy(() -> new UploadPermission(
                UPLOAD_ID, "jpg", null, 1024L,
                List.of(), null, UploadVisibility.PUBLIC, NOW, 0, false))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new UploadPermission(
                UPLOAD_ID, "jpg", null, 0L,
                List.of(), null, UploadVisibility.PUBLIC, NOW, 1, false))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsABlankExtension() {
        assertThatThrownBy(() -> new UploadPermission(
                UPLOAD_ID, " ", null, 1024L,
                List.of(), null, UploadVisibility.PUBLIC, NOW, 1, false))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void requiresAVisibility() {
        assertThatThrownBy(() -> new NewUpload(UPLOAD_ID, "eu-west", AssetId.generate(), null))
                .isInstanceOf(NullPointerException.class);
    }

    private static UploadPermission permission(Instant expiresAt) {
        return new UploadPermission(
                UPLOAD_ID, "jpg", "image/jpeg", 1024L,
                List.of("profile"), null, UploadVisibility.PUBLIC, expiresAt, 1, false);
    }
}
