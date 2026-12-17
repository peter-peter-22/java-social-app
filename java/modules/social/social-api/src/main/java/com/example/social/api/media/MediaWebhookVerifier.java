package com.example.social.api.media;

import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.Base64;
import java.util.List;

/** Verifies the caller allowlist, timestamp, and HMAC signature of a media outcome webhook. */
@Component
@RequiredArgsConstructor
@NullMarked
public class MediaWebhookVerifier {
    private static final String HMAC_ALGORITHM = "HmacSHA256";

    private final MediaWebhookProperties properties;
    private final Clock clock;

    public void verify(String remoteAddress, String keyId, String timestamp, String signature, byte[] body) {
        if (!allowed(remoteAddress))
            throw new MediaWebhookAuthenticationException("the webhook caller is not allowed");
        if (keyId == null || timestamp == null || signature == null)
            throw new MediaWebhookAuthenticationException("the webhook signature headers are missing");
        var secret = properties.secretFor(keyId);
        if (secret == null)
            throw new MediaWebhookAuthenticationException("the webhook key id is unknown");
        long epoch;
        try {
            epoch = Long.parseLong(timestamp);
        } catch (NumberFormatException e) {
            throw new MediaWebhookAuthenticationException("the webhook timestamp is invalid");
        }
        var now = clock.instant().getEpochSecond();
        if (Math.abs(now - epoch) > properties.clockSkew().toSeconds())
            throw new MediaWebhookAuthenticationException("the webhook timestamp is outside the tolerance");
        var expected = sign(secret, timestamp + "\n" + new String(body, StandardCharsets.UTF_8));
        if (!MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                signature.getBytes(StandardCharsets.UTF_8)))
            throw new MediaWebhookAuthenticationException("the webhook signature is invalid");
    }

    public boolean allowed(String remoteAddress) {
        if (properties.allowedCallers().isEmpty())
            return false;
        for (var rule : properties.allowedCallers())
            if (matches(remoteAddress, rule))
                return true;
        return false;
    }

    private static boolean matches(String remoteAddress, String rule) {
        try {
            if (!rule.contains("/"))
                return InetAddress.getByName(remoteAddress).equals(InetAddress.getByName(rule));
            var parts = rule.split("/", 2);
            var network = InetAddress.getByName(parts[0]).getAddress();
            var address = InetAddress.getByName(remoteAddress).getAddress();
            if (network.length != address.length)
                return false;
            int prefix = Integer.parseInt(parts[1]);
            for (int i = 0; i < network.length; i++) {
                int bits = Math.min(8, Math.max(0, prefix - i * 8));
                int mask = bits == 0 ? 0 : (0xFF << (8 - bits)) & 0xFF;
                if ((network[i] & mask) != (address[i] & mask))
                    return false;
            }
            return true;
        } catch (UnknownHostException | RuntimeException e) {
            return false;
        }
    }

    private static String sign(String secretBase64, String canonical) {
        try {
            var mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(Base64.getDecoder().decode(secretBase64), HMAC_ALGORITHM));
            return Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(mac.doFinal(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC-SHA256 is not available", e);
        }
    }
}
