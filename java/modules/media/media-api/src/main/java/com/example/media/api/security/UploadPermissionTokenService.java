package com.example.media.api.security;

import com.example.media.contract.upload.UploadId;
import com.example.media.contract.upload.UploadPermission;
import com.example.media.contract.upload.UploadPermissionDeniedException;
import com.example.media.contract.upload.UploadPermissionExpiredException;
import com.example.media.contract.upload.UploadVisibility;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

/**
 * Signs and verifies the stateless upload permission tokens with Ed25519.
 *
 * <p>The token is {@code up3_<base64url(claims)>.<base64url(signature)>}; the signature is the
 * 64-byte Ed25519 signature over the {@code up3\n} domain prefix followed by the encoded claims.
 * The claims are a newline-separated payload versioned by its first line; they carry the upload
 * id, the constraints, the expiry, the use budget, the visibility, and the webhook flag (there is
 * no upload key and no separate permission id). The key id travels inside the claims and selects
 * the verifying public key before any signature work, so a key rotation is an overlap of the
 * current and previous public keys.</p>
 */
@Service
@RequiredArgsConstructor
@NullMarked
public class UploadPermissionTokenService {
    static final String TOKEN_PREFIX = "up3_";
    private static final String REQUEST_PREFIX = "up3\n";
    private static final String VERSION = "3";
    private static final String NONE = "-";
    private static final int LINE_COUNT = 12;

    private final UploadPermissionProperties properties;
    private final Clock clock;

    /** Creates the raw token for the verified permission claims with the current signing key. */
    public String sign(UploadPermission permission) {
        if (!properties.issuanceEnabled())
            throw new IllegalStateException(
                    "this deployment has no upload permission signing key (media.upload-permission.private-key)");
        var payload = encode(permission, properties.keyId());
        var payload64 = HmacSupport.base64Url(payload.getBytes(StandardCharsets.UTF_8));
        var signature = Ed25519Keys.sign(
                Ed25519Keys.privateKeyFromSeed(
                        Base64.getDecoder().decode(properties.privateKey())),
                (REQUEST_PREFIX + payload64).getBytes(StandardCharsets.UTF_8));
        return TOKEN_PREFIX + payload64 + "." + HmacSupport.base64Url(signature);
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
        var publicKey = properties.publicKeyFor(keyId);
        if (publicKey == null)
            throw new UploadPermissionDeniedException("the upload permission token uses an unknown key");
        byte[] signatureBytes;
        try {
            signatureBytes = HmacSupport.decodeBase64Url(presentedSignature);
        } catch (IllegalArgumentException e) {
            throw new UploadPermissionDeniedException("the upload permission signature is invalid");
        }
        if (!Ed25519Keys.verify(
                Ed25519Keys.publicKeyFromRaw(Base64.getDecoder().decode(publicKey)),
                (REQUEST_PREFIX + payload64).getBytes(StandardCharsets.UTF_8),
                signatureBytes))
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
                HmacSupport.base64UrlText(permission.uploadId().value().toString()),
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
                new UploadId(UUID.fromString(HmacSupport.decodeBase64UrlText(lines[2]))),
                HmacSupport.decodeBase64UrlText(lines[3]),
                decodeOptional(lines[4]),
                NONE.equals(lines[5]) ? null : Long.valueOf(lines[5]),
                decodeList(lines[11]),
                decodeOptional(lines[10]),
                UploadVisibility.valueOf(HmacSupport.decodeBase64UrlText(lines[6])),
                Instant.ofEpochSecond(Long.parseLong(lines[7])),
                Integer.parseInt(lines[8]),
                parseBoolean(lines[9]));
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
