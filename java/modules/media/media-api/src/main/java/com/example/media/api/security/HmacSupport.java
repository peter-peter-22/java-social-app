package com.example.media.api.security;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Base64;

/** Shared HMAC-SHA256 and base64url helpers for signed credentials and webhook payloads. */
public final class HmacSupport {
    private static final String HMAC_ALGORITHM = "HmacSHA256";

    private HmacSupport() {
    }

    public static String base64Url(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    public static byte[] decodeBase64Url(String value) {
        return Base64.getUrlDecoder().decode(value);
    }

    public static String base64UrlText(String value) {
        return base64Url(value.getBytes(StandardCharsets.UTF_8));
    }

    public static String decodeBase64UrlText(String value) {
        return new String(decodeBase64Url(value), StandardCharsets.UTF_8);
    }

    public static byte[] hmac(String secretBase64, String canonical) {
        try {
            var mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(Base64.getDecoder().decode(secretBase64), HMAC_ALGORITHM));
            return mac.doFinal(canonical.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC-SHA256 is not available", e);
        }
    }

    public static String signature(String secretBase64, String canonical) {
        return base64Url(hmac(secretBase64, canonical));
    }
}
