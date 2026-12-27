package com.example.media.api.security;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The Ed25519 key configuration: length, base64, key-pair consistency, and rotation rules. */
class UploadPermissionPropertiesTest {
    private static final Duration TTL = Duration.ofMinutes(10);
    private static final Duration MAX_TTL = Duration.ofHours(1);
    private static final Duration SKEW = Duration.ofSeconds(5);
    private static final UploadPermissionTestKeys.Key CURRENT = UploadPermissionTestKeys.generate();
    private static final UploadPermissionTestKeys.Key PREVIOUS = UploadPermissionTestKeys.generate();

    @Test
    void loadsAnIssuingConfiguration() {
        var properties = properties("k1", CURRENT.seed(), CURRENT.publicKey(), null, null);

        assertThat(properties.issuanceEnabled()).isTrue();
        assertThat(properties.publicKeyFor("k1")).isEqualTo(CURRENT.publicKey());
        assertThat(properties.publicKeyFor("other")).isNull();
    }

    @Test
    void aVerifierOnlyConfigurationHasNoSigningKey() {
        var properties = properties("k1", null, CURRENT.publicKey(), "k0", PREVIOUS.publicKey());

        assertThat(properties.issuanceEnabled()).isFalse();
        assertThat(properties.publicKeyFor("k1")).isEqualTo(CURRENT.publicKey());
        assertThat(properties.publicKeyFor("k0")).isEqualTo(PREVIOUS.publicKey());
    }

    @Test
    void rejectsAKeyThatIsNotA32ByteBase64Ed25519Key() {
        assertThatThrownBy(() -> properties("k1", null, null, null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> properties("k1", null, "not-base64!", null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> properties("k1", null, base64(new byte[16]), null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> properties("k1", base64(new byte[16]), CURRENT.publicKey(), null, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsAPrivateKeyThatDoesNotMatchThePublicKey() {
        assertThatThrownBy(() -> properties(
                "k1", PREVIOUS.seed(), CURRENT.publicKey(), null, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("does not match");
    }

    @Test
    void rejectsAHalfConfiguredOrRepeatedPreviousKey() {
        assertThatThrownBy(() -> properties(
                "k1", CURRENT.seed(), CURRENT.publicKey(), "k0", null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> properties(
                "k1", CURRENT.seed(), CURRENT.publicKey(), null, PREVIOUS.publicKey()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> properties(
                "k1", CURRENT.seed(), CURRENT.publicKey(), "k1", PREVIOUS.publicKey()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("differ");
    }

    private static UploadPermissionProperties properties(
            String keyId, String privateKey, String publicKey,
            String previousKeyId, String previousPublicKey) {
        return new UploadPermissionProperties(
                true, TTL, MAX_TTL, 1, 3, keyId, privateKey, publicKey,
                previousKeyId, previousPublicKey, SKEW);
    }

    private static String base64(byte[] bytes) {
        return Base64.getEncoder().encodeToString(bytes);
    }
}
