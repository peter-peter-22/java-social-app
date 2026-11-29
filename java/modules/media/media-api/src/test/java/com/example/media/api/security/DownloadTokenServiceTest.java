package com.example.media.api.security;

import com.example.media.api.upload.UploadNotFoundException;
import com.example.media.contract.asset.Asset;
import com.example.media.contract.asset.AssetDeliveryProtocol;
import com.example.media.contract.asset.AssetId;
import com.example.media.contract.asset.AssetPlacement;
import com.example.media.contract.asset.AssetStatus;
import com.example.media.contract.port.AssetStore;
import com.example.media.contract.port.UploadRegistry;
import com.example.media.contract.upload.Upload;
import com.example.media.contract.upload.UploadId;
import com.example.media.contract.upload.UploadKey;
import com.example.media.contract.upload.UploadVisibility;
import org.junit.jupiter.api.Test;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The download token contract: the canonical string, the HMAC-SHA256 signature, the verification
 * rules, and the rotation and clock-skew overlap. The canonical string and its signature are fixed
 * vectors, so a change to the format or the algorithm breaks this test instead of silently
 * invalidating every issued token.
 */
class DownloadTokenServiceTest {

    /** base64 of "0123456789abcdef0123456789abcdef" (32 bytes). */
    private static final String SECRET = "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=";
    /** base64 of "fedcba9876543210fedcba9876543210" (32 bytes), the current key of the rotation. */
    private static final String NEW_SECRET = "ZmVkY2JhOTg3NjU0MzIxMGZlZGNiYTk4NzY1NDMyMTA=";
    private static final String KEY_ID = "k1";
    private static final String NEW_KEY_ID = "k2";
    private static final Duration CLOCK_SKEW = Duration.ofSeconds(5);
    private static final Instant NOW = Instant.parse("2026-11-25T12:00:00Z");

    private static final UploadKey KEY = new UploadKey("cover");
    private static final String VERSION = "1790000000123";
    private static final long EXPIRES = 1790000000L;
    /** A future expiry (relative to {@link #NOW}), so a token is valid unless its signature is wrong. */
    private static final long VALID_EXPIRES = NOW.getEpochSecond() + 600;
    private static final UploadId UPLOAD_ID = new UploadId(UUID.fromString("11111111-1111-1111-1111-111111111111"));
    private static final String CANONICAL =
            "m1\nread\nk1\n11111111-1111-1111-1111-111111111111\ncover\n1790000000123\n1790000000";

    private final UploadRegistry registry = mock();
    private final AssetStore assetStore = mock();
    private final DownloadTokenProperties properties = new DownloadTokenProperties(
            SECRET, KEY_ID, null, null, Duration.ofMinutes(15), Duration.ofHours(1), CLOCK_SKEW);
    private final DownloadTokenService service =
            new DownloadTokenService(registry, assetStore, properties, Clock.fixed(NOW, ZoneOffset.UTC));
    /** A deployment in the middle of a rotation: {@code k2} signs, {@code k1} still verifies. */
    private final DownloadTokenProperties rotatedProperties = new DownloadTokenProperties(
            NEW_SECRET, NEW_KEY_ID, KEY_ID, SECRET,
            Duration.ofMinutes(15), Duration.ofHours(1), CLOCK_SKEW);
    private final DownloadTokenService rotatedService =
            new DownloadTokenService(registry, assetStore, rotatedProperties, Clock.fixed(NOW, ZoneOffset.UTC));

    private final Asset asset = new Asset(
            AssetId.generate(), new AssetPlacement("eu-west", "uploads"),
            AssetStatus.READY, AssetDeliveryProtocol.IMAGE,
            "image/webp", "original.webp", "webp",
            false, 3, java.util.List.of("original.webp"), null, null,
            Instant.ofEpochMilli(Long.parseLong(VERSION)));
    private final Upload upload = new Upload(
            UPLOAD_ID, KEY, asset.id(),
            UploadVisibility.PRIVATE, Instant.ofEpochMilli(Long.parseLong(VERSION)));

    @Test
    void signsTheFixedCanonicalVector() {
        // The signature must be exactly the HMAC-SHA256 of the documented canonical string.
        assertThat(service.sign(UPLOAD_ID, KEY, VERSION, EXPIRES)).isEqualTo(expectedSignature(CANONICAL));
    }

    @Test
    void verifiesATokenItIssued() {
        var credential = new DownloadCredential(VALID_EXPIRES, service.sign(UPLOAD_ID, KEY, VERSION, VALID_EXPIRES), KEY_ID);

        assertThat(service.verify(UPLOAD_ID, KEY, VERSION, credential)).isTrue();
    }

    @Test
    void aTamperedSignatureIsRejected() {
        var credential = new DownloadCredential(VALID_EXPIRES, service.sign(UPLOAD_ID, KEY, VERSION, VALID_EXPIRES) + "x", KEY_ID);

        assertThat(service.verify(UPLOAD_ID, KEY, VERSION, credential)).isFalse();
    }

    @Test
    void aTokenForAnotherKeyIdIsRejected() {
        var credential = new DownloadCredential(VALID_EXPIRES, service.sign(UPLOAD_ID, KEY, VERSION, VALID_EXPIRES), "other");

        assertThat(service.verify(UPLOAD_ID, KEY, VERSION, credential)).isFalse();
    }

    @Test
    void anExpiredTokenIsRejected() {
        // NOW (2026) is well after EXPIRES (epoch 1790000000), so the token is expired.
        var credential = new DownloadCredential(EXPIRES, service.sign(UPLOAD_ID, KEY, VERSION, EXPIRES), KEY_ID);

        assertThat(service.verify(UPLOAD_ID, KEY, VERSION, credential)).isFalse();
    }

    @Test
    void aTokenThatExpiredWithinTheClockSkewIsStillAccepted() {
        // The expiry passed 3 seconds ago; the 5-second tolerance covers the drift.
        var expires = NOW.getEpochSecond() - 3;
        var credential = new DownloadCredential(expires, service.sign(UPLOAD_ID, KEY, VERSION, expires), KEY_ID);

        assertThat(service.verify(UPLOAD_ID, KEY, VERSION, credential)).isTrue();
    }

    @Test
    void aTokenThatExpiredBeyondTheClockSkewIsRejected() {
        var expires = NOW.getEpochSecond() - CLOCK_SKEW.toSeconds() - 1;
        var credential = new DownloadCredential(expires, service.sign(UPLOAD_ID, KEY, VERSION, expires), KEY_ID);

        assertThat(service.verify(UPLOAD_ID, KEY, VERSION, credential)).isFalse();
    }

    @Test
    void aTokenSignedWithThePreviousKeyIsAcceptedDuringARotation() {
        // A token minted before the key change: signed with k1, verified while k2 is the current key.
        var canonical = "m1\nread\n" + KEY_ID + "\n" + UPLOAD_ID.value() + "\ncover\n" + VERSION + "\n" + VALID_EXPIRES;
        var credential = new DownloadCredential(VALID_EXPIRES, signature(SECRET, canonical), KEY_ID);

        assertThat(rotatedService.verify(UPLOAD_ID, KEY, VERSION, credential)).isTrue();
        assertThatCode(() -> rotatedService.authorizeRead(upload, asset, KEY, VERSION, credential))
                .doesNotThrowAnyException();
    }

    @Test
    void issuanceSignsWithTheCurrentKeyOfARotation() {
        when(registry.findUpload(any())).thenReturn(Optional.of(upload));
        when(assetStore.findAsset(upload.assetId())).thenReturn(Optional.of(asset));

        var issued = rotatedService.issue(KEY, null);

        assertThat(issued.uploadId()).isEqualTo(UPLOAD_ID);

        assertThat(issued.keyId()).isEqualTo(NEW_KEY_ID);
        assertThat(rotatedService.verify(
                issued.uploadId(), KEY, issued.version(),
                new DownloadCredential(issued.expires(), issued.signature(), issued.keyId()))).isTrue();
    }

    @Test
    void aTokenForAnotherVersionIsRejected() {
        var credential = new DownloadCredential(VALID_EXPIRES, service.sign(UPLOAD_ID, KEY, "other-version", VALID_EXPIRES), KEY_ID);

        // The signature is over "other-version"; verifying against the real version must fail.
        assertThat(service.verify(UPLOAD_ID, KEY, VERSION, credential)).isFalse();
    }

    @Test
    void aTokenForAnotherUploadKeyIsRejected() {
        var credential = new DownloadCredential(VALID_EXPIRES, service.sign(UPLOAD_ID, KEY, VERSION, VALID_EXPIRES), KEY_ID);

        assertThat(service.verify(UPLOAD_ID, new UploadKey("other"), VERSION, credential)).isFalse();
    }

    @Test
    void authorizesAPublicReadWithoutACredential() {
        var publicUpload = new Upload(upload.id(), KEY, upload.assetId(), UploadVisibility.PUBLIC, upload.createdAt());

        assertThatCode(() -> service.authorizeRead(publicUpload, asset, KEY, null, null)).doesNotThrowAnyException();
    }

    @Test
    void deniesAPrivateReadWithoutACredential() {
        assertThatThrownBy(() -> service.authorizeRead(upload, asset, KEY, VERSION, null))
                .isInstanceOf(DownloadDeniedException.class);
    }

    @Test
    void deniesAPrivateReadWithAWrongVersion() {
        var credential = new DownloadCredential(EXPIRES, service.sign(UPLOAD_ID, KEY, VERSION, EXPIRES), KEY_ID);

        assertThatThrownBy(() -> service.authorizeRead(upload, asset, KEY, "999", credential))
                .isInstanceOf(DownloadDeniedException.class);
    }

    @Test
    void authorizesAPrivateReadWithAValidCurrentVersionToken() {
        var validExpires = NOW.getEpochSecond() + 600;
        var credential = new DownloadCredential(validExpires, service.sign(UPLOAD_ID, KEY, VERSION, validExpires), KEY_ID);

        assertThatCode(() -> service.authorizeRead(upload, asset, KEY, VERSION, credential)).doesNotThrowAnyException();
    }

    @Test
    void issueComputesTheFileVersionAndClampsTheTtl() {
        when(registry.findUpload(any())).thenReturn(Optional.of(upload));
        when(assetStore.findAsset(upload.assetId())).thenReturn(Optional.of(asset));

        var issued = service.issue(KEY, 7200L);

        assertThat(issued.uploadId()).isEqualTo(UPLOAD_ID);
        assertThat(issued.version()).isEqualTo(VERSION);
        assertThat(issued.keyId()).isEqualTo(KEY_ID);
        // The requested TTL exceeds max-ttl (1h), so the expiry is clamped to the maximum.
        assertThat(issued.expires()).isEqualTo(NOW.getEpochSecond() + 3600);
        assertThat(service.verify(issued.uploadId(), KEY, issued.version(),
                new DownloadCredential(issued.expires(), issued.signature(), issued.keyId()))).isTrue();
    }

    @Test
    void issueWithoutAnUploadIsNotFound() {
        when(registry.findUpload(any())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.issue(KEY, null)).isInstanceOf(UploadNotFoundException.class);
    }


    @Test
    void aTokenForADeletedAndRecreatedUploadIdIsRejected() {
        // Same key and colliding version, but a new upload row: the old token must not verify.
        var otherId = new UploadId(UUID.fromString("22222222-2222-2222-2222-222222222222"));
        var credential = new DownloadCredential(
                VALID_EXPIRES, service.sign(UPLOAD_ID, KEY, VERSION, VALID_EXPIRES), KEY_ID);

        assertThat(service.verify(otherId, KEY, VERSION, credential)).isFalse();
    }

    @Test
    void issueVariantBindsTheVariantFileVersion() {
        var variantVersion = "1790000000456";
        var variantAsset = new Asset(
                AssetId.generate(), new AssetPlacement("eu-west", "uploads"),
                AssetStatus.READY, AssetDeliveryProtocol.IMAGE,
                "image/jpeg", "profile.jpg", "jpg",
                false, 3, java.util.List.of("profile.jpg"), null, null,
                Instant.ofEpochMilli(Long.parseLong(variantVersion)));
        var variant = new com.example.media.contract.variant.Variant(
                new com.example.media.contract.variant.VariantId(
                        UPLOAD_ID,
                        new com.example.media.contract.transformation.NamedTransformationId(UUID.randomUUID())),
                new com.example.media.contract.transformation.TransformationVersionId(UUID.randomUUID()),
                variantAsset.id(),
                Instant.ofEpochMilli(Long.parseLong(variantVersion)));
        when(registry.findUpload(any())).thenReturn(Optional.of(upload));
        when(registry.findVariant(KEY, "profile")).thenReturn(Optional.of(variant));
        when(assetStore.findAsset(variantAsset.id())).thenReturn(Optional.of(variantAsset));

        var issued = service.issueVariant(KEY, "profile", 600L);

        assertThat(issued.uploadId()).isEqualTo(UPLOAD_ID);
        assertThat(issued.version()).isEqualTo(variantVersion);
        assertThat(service.verify(issued.uploadId(), KEY, issued.version(),
                new DownloadCredential(issued.expires(), issued.signature(), issued.keyId()))).isTrue();
        // The variant token does not verify as the original file version.
        assertThat(service.verify(issued.uploadId(), KEY, VERSION,
                new DownloadCredential(issued.expires(), issued.signature(), issued.keyId()))).isFalse();
    }
    /** The reference HMAC-SHA256 of the fixed canonical vector, computed independently of the service. */
    private static String expectedSignature(String canonical) {
        return signature(SECRET, canonical);
    }


    /** The reference HMAC-SHA256 of a canonical string under a base64 secret. */
    private static String signature(String base64Secret, String canonical) {
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(Base64.getDecoder().decode(base64Secret), "HmacSHA256"));
            return Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(mac.doFinal(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}