package com.example.media.api.security;

import com.example.media.api.read.VariantNotFoundException;
import com.example.media.api.upload.UploadNotFoundException;
import com.example.media.contract.asset.Asset;
import com.example.media.contract.port.AssetStore;
import com.example.media.contract.port.UploadRegistry;
import com.example.media.contract.upload.Upload;
import com.example.media.contract.upload.UploadId;
import com.example.media.contract.upload.UploadKey;
import com.example.media.contract.upload.UploadVisibility;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;

/**
 * Issues and verifies the stateless download tokens that grant read access to one private file.
 *
 * <p>A token is an HMAC-SHA256 signature over a canonical string that binds the signing key id, the
 * upload id, the upload key, the file version, and the expiry:</p>
 *
 * <pre>{@code
 * canonical = "m1\nread\n" + keyId + "\n" + uploadId + "\n" + uploadKey + "\n" + version + "\n" + expiresEpochSeconds
 * signature = base64url(HMAC-SHA256(secret[keyId], canonical))
 * }</pre>
 *
 * <p>The version is {@link Asset#version()} (the file asset's creation instant as epoch
 * milliseconds, a numeric path segment), so a token minted for one file version cannot read another
 * file version. The upload id binds the token to one finalized upload row: deleting the upload and
 * re-uploading the same key creates a new upload id, so an old token no longer verifies even when
 * the version collides (same-millis recreate). One token opens every object of one file asset (an
 * HLS variant needs this: master playlist, track playlists, and segments share one asset and one
 * version). The original and each named variant are different assets with different versions, so
 * each needs its own token. The claims are public and unencrypted; the signature prevents
 * tampering. There is intentionally no revocation: a token is valid until it expires and cannot be
 * revoked earlier; keep the TTL short.</p>
 *
 * <p>Issuance always signs with the current key id; verification accepts the current key and the
 * previous one of a rotation, so tokens minted before a key change stay valid until they expire.
 * Verification also tolerates {@link DownloadTokenProperties#clockSkew()} of clock difference.
 * Issuance loads the finalized upload and its file asset to compute the file version and clamps the
 * requested TTL to the configured maximum. Enforcement ({@link #authorizeRead} and
 * {@link #authorizeVariant}) serves a {@code PUBLIC} upload to anyone and requires a valid,
 * current-version token for a {@code PRIVATE} one. A denial is a {@link DownloadDeniedException},
 * which the web layer delivers as 403.</p>
 */
@Service
@RequiredArgsConstructor
@NullMarked
public class DownloadTokenService {
    /** The domain-separated prefix: a download token can never be confused with another credential. */
    private static final String CANONICAL_PREFIX = "m1\nread\n";
    private static final String HMAC_ALGORITHM = "HmacSHA256";

    private final UploadRegistry uploadRegistry;
    private final AssetStore assetStore;
    private final DownloadTokenProperties properties;
    private final Clock clock;

    /**
     * Issues a download token for the original file of the upload.
     *
     * @throws UploadNotFoundException when there is no finalized upload for the key
     */
    public IssuedDownloadToken issue(UploadKey key, @Nullable Long expiresInSeconds) {
        var upload = uploadRegistry.findUpload(key)
                .orElseThrow(() -> new UploadNotFoundException(
                        "could not find upload with key: " + key.value()));
        var asset = assetStore.findAsset(upload.assetId())
                .orElseThrow(() -> new IllegalStateException(
                        "the asset of upload " + key.value() + " is missing"));
        var version = asset.version();
        var expires = clock.instant().getEpochSecond() + ttlSeconds(expiresInSeconds);
        return new IssuedDownloadToken(
                upload.id(), version, expires,
                sign(upload.id(), key, version, expires), properties.keyId());
    }

    /**
     * Issues a download token for one named variant file of the upload.
     *
     * @throws UploadNotFoundException when there is no finalized upload for the key
     * @throws VariantNotFoundException when the upload has no variant under the name
     */
    public IssuedDownloadToken issueVariant(
            UploadKey key, String transformationName, @Nullable Long expiresInSeconds) {
        var upload = uploadRegistry.findUpload(key)
                .orElseThrow(() -> new UploadNotFoundException(
                        "could not find upload with key: " + key.value()));
        var variant = uploadRegistry.findVariant(key, transformationName)
                .orElseThrow(() -> new VariantNotFoundException(
                        "could not find variant " + transformationName + " of upload " + key.value()));
        var asset = assetStore.findAsset(variant.assetId())
                .orElseThrow(() -> new IllegalStateException(
                        "the asset of variant " + transformationName + " of upload " + key.value() + " is missing"));
        var version = asset.version();
        var expires = clock.instant().getEpochSecond() + ttlSeconds(expiresInSeconds);
        return new IssuedDownloadToken(
                upload.id(), version, expires,
                sign(upload.id(), key, version, expires), properties.keyId());
    }

    /**
     * Authorizes a read of the original file. A public upload is readable by anyone and the
     * credential is ignored. A private upload requires a credential whose signature matches the
     * current original asset version of this upload id and which has not expired; anything else is
     * denied.
     *
     * @throws DownloadDeniedException when a private read is not authorized
     */
    public void authorizeRead(
            Upload upload,
            Asset asset,
            UploadKey key,
            @Nullable String version,
            @Nullable DownloadCredential credential
    ) {
        if (upload.visibility() == UploadVisibility.PUBLIC)
            return;
        if (version == null || credential == null)
            throw new DownloadDeniedException("a read of a private upload requires a download token");
        if (!asset.version().equals(version))
            throw new DownloadDeniedException("the download token is not for the current version of the file");
        if (!verify(upload.id(), key, version, credential))
            throw new DownloadDeniedException("the download token is invalid or expired");
    }

    /**
     * Authorizes a read of one variant file. Like the original read, but bound to the variant
     * asset's version instead of the original asset's version.
     *
     * @throws DownloadDeniedException when a private read is not authorized
     */
    public void authorizeVariant(
            Upload upload,
            Asset asset,
            UploadKey key,
            @Nullable String version,
            @Nullable DownloadCredential credential
    ) {
        if (upload.visibility() == UploadVisibility.PUBLIC)
            return;
        if (version == null || credential == null)
            throw new DownloadDeniedException("a read of a private upload requires a download token");
        if (!asset.version().equals(version))
            throw new DownloadDeniedException("the download token is not for the current version of the file");
        if (!verify(upload.id(), key, version, credential))
            throw new DownloadDeniedException("the download token is invalid or expired");
    }

    /** Signs the canonical string of the current key: what issuance hands out. */
    String sign(UploadId uploadId, UploadKey key, String version, long expiresEpochSecond) {
        return signature(
                properties.keyId(), properties.secret(), uploadId, key, version, expiresEpochSecond);
    }

    /**
     * Verifies the presented credential's signature and expiry. The signature is computed with the
     * key the credential names (the current key or the previous one of a rotation) and compared in
     * constant time with {@link MessageDigest#isEqual}, so a wrong signature leaks no timing hint. A
     * token whose expiry passed no longer than the configured clock skew ago is still accepted.
     */
    boolean verify(
            UploadId uploadId, UploadKey key, String version, DownloadCredential credential) {
        var secret = properties.secretFor(credential.keyId());
        if (secret == null)
            return false;
        var expected = signature(
                credential.keyId(), secret, uploadId, key, version, credential.expires());
        if (!MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                credential.signature().getBytes(StandardCharsets.UTF_8)))
            return false;
        return clock.instant().isBefore(
                Instant.ofEpochSecond(credential.expires()).plus(properties.clockSkew()));
    }

    /** The base64url HMAC-SHA256 of the canonical string under the given key. */
    private static String signature(
            String keyId,
            String secret,
            UploadId uploadId,
            UploadKey key,
            String version,
            long expiresEpochSecond) {
        var canonical = CANONICAL_PREFIX
                + keyId + "\n"
                + uploadId.value() + "\n"
                + key.value() + "\n"
                + version + "\n"
                + expiresEpochSecond;
        return base64Url(hmac(secret, canonical));
    }

    private static byte[] hmac(String secret, String canonical) {
        try {
            var mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(Base64.getDecoder().decode(secret), HMAC_ALGORITHM));
            return mac.doFinal(canonical.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC-SHA256 is not available", e);
        }
    }

    /** The token lifetime: the default when the request leaves it out, clamped to the maximum. */
    private long ttlSeconds(@Nullable Long expiresInSeconds) {
        if (expiresInSeconds == null)
            return properties.ttl().toSeconds();
        if (expiresInSeconds <= 0)
            throw new IllegalArgumentException("the download token TTL must be positive: " + expiresInSeconds);
        return Math.min(expiresInSeconds, properties.maxTtl().toSeconds());
    }

    private static String base64Url(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /**
     * An issued download token: the upload it is bound to, the file version it is bound to, its
     * expiry as epoch seconds, its signature, and the signing key id. The version is the last path
     * segment of a read URL; together with the upload key, the rest are the {@code e}, {@code s},
     * and {@code k} query parameters. The upload id travels only in the signature, never in the
     * URL.
     */
    public record IssuedDownloadToken(
            UploadId uploadId, String version, long expires, String signature, String keyId) {
    }
}