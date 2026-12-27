package com.example.social.api.media;

import org.junit.jupiter.api.Test;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MediaWebhookVerifierTest {
    private static final String SECRET = "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=";
    private static final Instant NOW = Instant.parse("2026-12-17T12:00:00Z");
    private final MediaWebhookProperties properties = new MediaWebhookProperties(
            List.of("127.0.0.1", "10.0.0.0/8"), SECRET, "k1", null, null, Duration.ofSeconds(5));
    private final MediaWebhookVerifier verifier = new MediaWebhookVerifier(properties, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void acceptsAWhitelistedSignedCaller() {
        var body = "{\"uploadId\":\"11111111-1111-1111-1111-111111111111\"}".getBytes(StandardCharsets.UTF_8);
        var timestamp = Long.toString(NOW.getEpochSecond());

        verifier.verify("127.0.0.1", "k1", timestamp, sign(timestamp + "\n" + new String(body, StandardCharsets.UTF_8)), body);
        verifier.verify("10.1.2.3", "k1", timestamp, sign(timestamp + "\n" + new String(body, StandardCharsets.UTF_8)), body);
    }

    @Test
    void rejectsANonWhitelistedCaller() {
        assertThat(verifier.allowed("11.0.0.1")).isFalse();
        assertThat(verifier.allowed("10.1.2.3")).isTrue();
    }

    @Test
    void rejectsAWrongSignatureOrStaleTimestamp() {
        var body = "{}".getBytes(StandardCharsets.UTF_8);
        var timestamp = Long.toString(NOW.getEpochSecond());

        assertThatThrownBy(() -> verifier.verify("127.0.0.1", "k1", timestamp, "wrong", body))
                .isInstanceOf(MediaWebhookAuthenticationException.class);
        assertThatThrownBy(() -> verifier.verify("127.0.0.1", "k1",
                Long.toString(NOW.plusSeconds(60).getEpochSecond()), sign("x"), body))
                .isInstanceOf(MediaWebhookAuthenticationException.class);
    }

    private static String sign(String canonical) {
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(Base64.getDecoder().decode(SECRET), "HmacSHA256"));
            return Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(mac.doFinal(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
