package com.example.media.api.security;

import com.example.media.contract.upload.UploadKey;
import com.example.media.contract.upload.UploadPermission;
import com.example.media.contract.upload.UploadPermissionDeniedException;
import com.example.media.contract.upload.UploadPermissionExpiredException;
import com.example.media.contract.upload.UploadPermissionId;
import com.example.media.contract.upload.UploadVisibility;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Signs and verifies the stateless upload permission tokens. The token is
 * {@code up2_<base64url(claims)>.<base64url(HMAC-SHA256)>}; the claims carry every constraint,
 * expiry, use budget, permission id, and webhook flag. Verification is constant-time and supports
 * the same current/previous key rotation as the download tokens.
 */
@Service
@RequiredArgsConstructor
@NullMarked
public class UploadPermissionTokenService {
    static final String TOKEN_PREFIX = "up2_";
    private static final String REQUEST_PREFIX = "up2\n";
    private static final String VERSION = "2";
    private static final String NONE = "-";
    private static final int LINE_COUNT = 13;

    private final UploadPermissionProperties properties;
    private final Clock clock;

    /** Creates the raw token for the verified permission claims. */
    public String sign(UploadPermission permission) {
        var payload = encode(permission, properties.keyId());
        var payload64 = HmacSupport.base64Url(payload.getBytes(StandardCharsets.UTF_8));
        var signature = HmacSupport.signature(properties.secret(), REQUEST_PREFIX + payload64);
        return TOKEN_PREFIX + payload64 + "." + signature;
    }

    /** Verifies the token and returns its claims. */
    public UploadPermission verify(String token) {
        if (!token.startsWith(TOKEN_PREFIX))
            throw new UploadPermissionDeniedException("the token is not an upload permission");
        var body = token.substring(TOKEN_PREFIX.length());
        var dot = body.indexOf('.');
        if (dot <= 0 || dot != body.lastIndexOf('.'))
            throw new UploadPermissionDeniedException("the upload permission token is malformed");
        var payload64 = body.substring(0, dot);
        var presentedSignature = body.substring(dot + 1);
        String payload;
        try {
            payload = HmacSupport.decodeBase64UrlText(payload64);
        } catch (IllegalArgumentException e) {
            throw new UploadPermissionDeniedException("the upload permission token is malformed");
        }
        var lines = payload.split("\n", -1);
        if (lines.length != LINE_COUNT || !VERSION.equals(lines[0]))
            throw new UploadPermissionDeniedException("the upload permission token is malformed");
        String keyId;
        try {
            keyId = HmacSupport.decodeBase64UrlText(lines[1]);
        } catch (IllegalArgumentException e) {
            throw new UploadPermissionDeniedException("the upload permission token is malformed");
        }
        var secret = properties.secretFor(keyId);
        if (secret == null)
            throw new UploadPermissionDeniedException("the upload permission token uses an unknown key");
        var expectedSignature = HmacSupport.signature(secret, REQUEST_PREFIX + payload64);
        if (!MessageDigest.isEqual(
                expectedSignature.getBytes(StandardCharsets.UTF_8),
                presentedSignature.getBytes(StandardCharsets.UTF_8)))
            throw new UploadPermissionDeniedException("the upload permission signature is invalid");

        UploadPermission permission;
        try {
            permission = decode(lines);
        } catch (RuntimeException e) {
            throw new UploadPermissionDeniedException("the upload permission claims are invalid");
        }
        if (!permission.isUnexpiredAt(clock.instant().minus(properties.clockSkew())))
            throw new UploadPermissionExpiredException(
                    "the upload permission expired at " + permission.expiresAt());
        return permission;
    }

    private static String encode(UploadPermission permission, String keyId) {
        var lines = List.of(
                VERSION,
                HmacSupport.base64UrlText(keyId),
                HmacSupport.base64UrlText(permission.id().value().toString()),
                HmacSupport.base64UrlText(permission.uploadKey().value()),
                HmacSupport.base64UrlText(permission.extension()),
                optionalText(permission.contentType()),
                permission.maxBytes() == null ? NONE : permission.maxBytes().toString(),
                HmacSupport.base64UrlText(permission.visibility().name()),
                Long.toString(permission.expiresAt().getEpochSecond()),
                Integer.toString(permission.maxUses()),
                Boolean.toString(permission.webhookEnabled()),
                optionalText(permission.incomingTransformationName()),
                encodeList(permission.eagerTransformationNames()));
        return String.join("\n", lines);
    }

    private static UploadPermission decode(String[] lines) {
        return new UploadPermission(
                new UploadPermissionId(UUID.fromString(HmacSupport.decodeBase64UrlText(lines[2]))),
                new UploadKey(HmacSupport.decodeBase64UrlText(lines[3])),
                HmacSupport.decodeBase64UrlText(lines[4]),
                decodeOptional(lines[5]),
                NONE.equals(lines[6]) ? null : Long.valueOf(lines[6]),
                decodeList(lines[12]),
                decodeOptional(lines[11]),
                UploadVisibility.valueOf(HmacSupport.decodeBase64UrlText(lines[7])),
                Instant.ofEpochSecond(Long.parseLong(lines[8])),
                Integer.parseInt(lines[9]),
                parseBoolean(lines[10]));
    }

    private static boolean parseBoolean(String value) {
        if ("true".equals(value))
            return true;
        if ("false".equals(value))
            return false;
        throw new IllegalArgumentException("invalid boolean: " + value);
    }

    private static String optionalText(@Nullable String value) {
        return value == null ? NONE : HmacSupport.base64UrlText(value);
    }

    private static @Nullable String decodeOptional(String encoded) {
        return NONE.equals(encoded) ? null : HmacSupport.decodeBase64UrlText(encoded);
    }

    private static String encodeList(List<String> values) {
        if (values.isEmpty())
            return "";
        return String.join(":", values.stream().map(HmacSupport::base64UrlText).toList());
    }

    private static List<String> decodeList(String encoded) {
        if (encoded.isEmpty())
            return List.of();
        var values = new ArrayList<String>();
        for (var part : encoded.split(":", -1))
            values.add(HmacSupport.decodeBase64UrlText(part));
        return values;
    }
}
