package com.example.media.api.security;

import com.example.media.contract.upload.UploadPermissionDeniedException;
import com.example.media.contract.upload.UploadPermissionExpiredException;
import com.example.media.contract.upload.UploadVisibility;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.interfaces.EdECPrivateKey;
import java.security.spec.EdECPoint;
import java.security.spec.EdECPrivateKeySpec;
import java.security.spec.EdECPublicKeySpec;
import java.security.spec.NamedParameterSpec;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Step 1 certification spike of the media multi-region plan (verification gate 3): the Ed25519
 * upload-permission token codec on the JDK alone, before step 2 replaces the HMAC codec.
 *
 * <p>This is a spike, not production code: nothing in {@code src/main} changes. The token shape is
 * the current one plus the step-2 identity change:
 * {@code up3_<base64url(claims)>.<base64url(signature)>}, a newline-separated claims payload keyed
 * by one {@code uploadId}, the key id inside the payload, and the signature over the {@code up3\n}
 * domain prefix followed by the encoded payload. The claims are the step-2 shape (no upload key,
 * no permission id), so the spike certifies the payload the real codec will sign.</p>
 *
 * <p>Measured on the JDK 25 toolchain, no extra dependency and no pinned image:</p>
 * <ul>
 *   <li>{@code Signature}, {@code KeyFactory} and {@code KeyPairGenerator} with the
 *       {@code "Ed25519"} algorithm match RFC 8032 section 7.1 test vector 1 byte for byte: the raw
 *       64-byte signature and the public key recovered from its 32-byte compressed point.</li>
 *   <li>A signature is 64 raw bytes, which is 86 unpadded base64url characters (the HMAC-SHA256
 *       signature is 32 bytes / 43 characters). The token stays one URL-safe segment.</li>
 *   <li>The payload's {@code kid} selects the verifying public key before any signature work, and
 *       the signature covers the {@code kid} and every claim. An unknown {@code kid} is denied
 *       without touching a key.</li>
 *   <li>Key material fits the existing base64 configuration style: a private key is its 32-byte
 *       seed (the JDK PKCS#8 encoding is 48 bytes), a public key is its 32-byte compressed point
 *       (the JDK X.509 SPKI encoding is 44 bytes) and loads with {@code EdECPrivateKeySpec} /
 *       {@code EdECPublicKeySpec}.</li>
 *   <li>The JDK has no public API to derive the public key from the seed, so the issuer
 *       configuration carries the seed and every verifier carries the public keys (current and
 *       previous); operators derive the public half out of band.</li>
 *   <li>Test signing needs no endpoint: a fixture holding a private key mints a token that a
 *       verifier holding only the public keys accepts, including a pre-rotation token signed by
 *       the previous private key the server no longer signs with.</li>
 * </ul>
 */
class Ed25519TokenCodecSpikeTest {
    private static final Instant NOW = Instant.parse("2026-12-01T12:00:00Z");
    private static final Duration CLOCK_SKEW = Duration.ofSeconds(5);
    private static final UUID UPLOAD_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");

    private static final String TOKEN_PREFIX = "up3_";
    private static final String REQUEST_PREFIX = "up3\n";
    private static final String VERSION = "3";
    private static final String NONE = "-";
    private static final int LINE_COUNT = 12;
    private static final String SIGNATURE_ALGORITHM = "Ed25519";

    /** RFC 8032 section 7.1, TEST 1 (empty message): seed, public key, and signature. */
    private static final String RFC8032_SEED =
            "9d61b19deffd5a60ba844af492ec2cc44449c5697b326919703bac031cae7f60";
    private static final String RFC8032_PUBLIC_KEY =
            "d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a";
    private static final String RFC8032_SIGNATURE =
            "e5564300c360ac729086e2cc806e828a84877f1eb8e5d974d873e06522490155"
                    + "5fb8821590a33bacc61e39701cf9b46bd25bf5f0595bbe24655141438e7a100b";

    private final KeyPair previousKey = generatedKeyPair();
    private final KeyPair currentKey = generatedKeyPair();
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);

    @Test
    void matchesTheRfc8032TestVector() {
        var seed = HexFormat.of().parseHex(RFC8032_SEED);
        var publicKey = publicKeyFromRaw(HexFormat.of().parseHex(RFC8032_PUBLIC_KEY));

        var signature = rawSign(privateKeyFromSeed(seed), new byte[0]);

        assertThat(HexFormat.of().formatHex(signature)).isEqualTo(RFC8032_SIGNATURE);
        assertThat(signature).hasSize(64);
        assertThat(base64Url(signature)).hasSize(86).doesNotContain("=", "+", "/");
        assertThat(verifySignature(publicKey, new byte[0], signature)).isTrue();
    }

    @Test
    void roundTripsTheClaimsThroughASignedToken() {
        var claims = claims(NOW.plusSeconds(600));

        var token = signer("k2", currentKey).sign(claims);

        assertThat(token).startsWith(TOKEN_PREFIX).doesNotContain("=", "+", "/");
        assertThat(token.substring(TOKEN_PREFIX.length()).split("\\.", -1)).hasSize(2);
        assertThat(verifier().verify(token)).isEqualTo(claims);
    }

    @Test
    void rejectsATamperedPayloadOrSignature() {
        var token = signer("k2", currentKey).sign(claims(NOW.plusSeconds(600)));

        var signature = decodeBase64Url(token.substring(token.indexOf('.') + 1));
        signature[0] ^= 0x01;
        var tamperedSignature = token.substring(0, token.indexOf('.') + 1) + base64Url(signature);
        assertThatThrownBy(() -> verifier().verify(tamperedSignature))
                .isInstanceOf(UploadPermissionDeniedException.class)
                .hasMessageContaining("signature");

        var payload = decodeBase64UrlText(payloadOf(token));
        var tamperedPayload = payload.replace(base64UrlText("thumb"), base64UrlText("admin"));
        assertThat(tamperedPayload).isNotEqualTo(payload);
        assertThatThrownBy(() -> verifier().verify(withPayload(token, tamperedPayload)))
                .isInstanceOf(UploadPermissionDeniedException.class)
                .hasMessageContaining("signature");
    }

    @Test
    void rejectsASignatureThatOmitsTheDomainPrefix() {
        var token = signer("k2", currentKey).sign(claims(NOW.plusSeconds(600)));
        var payload64 = payloadOf(token);

        var bare = TOKEN_PREFIX + payload64 + "."
                + base64Url(rawSign(currentKey.getPrivate(), payload64.getBytes(StandardCharsets.UTF_8)));

        assertThatThrownBy(() -> verifier().verify(bare))
                .isInstanceOf(UploadPermissionDeniedException.class)
                .hasMessageContaining("signature");
    }

    @Test
    void rejectsATokenSignedByAnotherPrivateKey() {
        var intruder = generatedKeyPair();
        // The claims name the current key id; the signature is made with an unrelated private key.
        var token = new Signer("k2", intruder.getPrivate()).sign(claims(NOW.plusSeconds(600)));

        assertThatThrownBy(() -> verifier().verify(token))
                .isInstanceOf(UploadPermissionDeniedException.class)
                .hasMessageContaining("signature");
    }

    @Test
    void rejectsATokenWithAnUnknownKeyId() {
        var token = new Signer("k9", currentKey.getPrivate()).sign(claims(NOW.plusSeconds(600)));

        assertThatThrownBy(() -> verifier().verify(token))
                .isInstanceOf(UploadPermissionDeniedException.class)
                .hasMessageContaining("unknown key");
    }

    @Test
    void verifiesThePreviousKeyDuringARotation() {
        var claims = claims(NOW.plusSeconds(600));
        // The server signs with the current key only; a test fixture holding the old private key
        // mints the pre-rotation token itself. The verifier holds the old public key as previous.
        var previousToken = signer("k1", previousKey).sign(claims);
        var currentToken = signer("k2", currentKey).sign(claims);

        assertThat(verifier().verify(previousToken)).isEqualTo(claims);
        assertThat(verifier().verify(currentToken)).isEqualTo(claims);

        // Once the previous key is dropped, the old token is denied as an unknown key.
        var currentOnly = new Verifier(Map.of("k2", currentKey.getPublic()), CLOCK_SKEW, clock);
        assertThatThrownBy(() -> currentOnly.verify(previousToken))
                .isInstanceOf(UploadPermissionDeniedException.class)
                .hasMessageContaining("unknown key");
        assertThat(currentOnly.verify(currentToken)).isEqualTo(claims);
    }

    @Test
    void acceptsATokenThatExpiredWithinTheClockSkewOnly() {
        var withinSkew = claims(NOW.minusSeconds(3));
        var beyondSkew = claims(NOW.minusSeconds(6));

        assertThat(verifier().verify(signer("k2", currentKey).sign(withinSkew))).isEqualTo(withinSkew);
        assertThatThrownBy(() -> verifier().verify(signer("k2", currentKey).sign(beyondSkew)))
                .isInstanceOf(UploadPermissionExpiredException.class);
    }

    @Test
    void loadsRawKeyMaterialWithoutALibrary() {
        var keyPair = generatedKeyPair();

        var seed = rawSeed(keyPair.getPrivate());
        var publicKey = publicKeyFromRaw(rawPublicKey(keyPair.getPublic()));

        assertThat(seed).hasSize(32);
        assertThat(rawPublicKey(keyPair.getPublic())).hasSize(32);
        assertThat(keyPair.getPrivate().getEncoded()).hasSize(48);
        assertThat(keyPair.getPublic().getEncoded()).hasSize(44);
        assertThat(rawPublicKey(publicKey)).isEqualTo(rawPublicKey(keyPair.getPublic()));

        var message = "up3\nclaims".getBytes(StandardCharsets.UTF_8);
        assertThat(verifySignature(publicKey, message, rawSign(privateKeyFromSeed(seed), message))).isTrue();
    }

    /** The issuer side of one key pair: the claims are encoded and signed with its private key. */
    private Signer signer(String keyId, KeyPair keyPair) {
        return new Signer(keyId, keyPair.getPrivate());
    }

    /** The media-api side of a rotation: the current key and the previous key, public halves only. */
    private Verifier verifier() {
        return new Verifier(
                Map.of("k2", currentKey.getPublic(), "k1", previousKey.getPublic()), CLOCK_SKEW, clock);
    }

    private static Claims claims(Instant expiresAt) {
        return new Claims(
                UPLOAD_ID, "jpg", "image/jpeg", 10485760L, List.of("profile", "thumb"), "optimize",
                UploadVisibility.PRIVATE, expiresAt, 3, true);
    }

    private static String encode(Claims claims, String keyId) {
        var lines = List.of(
                VERSION,
                base64UrlText(keyId),
                base64UrlText(claims.uploadId().toString()),
                base64UrlText(claims.extension()),
                optionalText(claims.contentType()),
                claims.maxBytes() == null ? NONE : claims.maxBytes().toString(),
                base64UrlText(claims.visibility().name()),
                Long.toString(claims.expiresAt().getEpochSecond()),
                Integer.toString(claims.maxUses()),
                Boolean.toString(claims.webhookEnabled()),
                optionalText(claims.incomingTransformationName()),
                encodeList(claims.eagerTransformationNames()));
        return String.join("\n", lines);
    }

    private static Claims decode(String[] lines) {
        return new Claims(
                UUID.fromString(decodeBase64UrlText(lines[2])),
                decodeBase64UrlText(lines[3]),
                decodeOptional(lines[4]),
                NONE.equals(lines[5]) ? null : Long.valueOf(lines[5]),
                decodeList(lines[11]),
                decodeOptional(lines[10]),
                UploadVisibility.valueOf(decodeBase64UrlText(lines[6])),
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
        return value == null ? NONE : base64UrlText(value);
    }

    private static @Nullable String decodeOptional(String encoded) {
        return NONE.equals(encoded) ? null : decodeBase64UrlText(encoded);
    }

    private static String encodeList(List<String> values) {
        if (values.isEmpty())
            return "";
        return String.join(":", values.stream().map(Ed25519TokenCodecSpikeTest::base64UrlText).toList());
    }

    private static List<String> decodeList(String encoded) {
        if (encoded.isEmpty())
            return List.of();
        var values = new ArrayList<String>();
        for (var part : encoded.split(":", -1))
            values.add(decodeBase64UrlText(part));
        return values;
    }

    private static String payloadOf(String token) {
        return token.substring(TOKEN_PREFIX.length(), token.indexOf('.'));
    }

    private static String withPayload(String token, String payload) {
        return token.substring(0, TOKEN_PREFIX.length())
                + base64Url(payload.getBytes(StandardCharsets.UTF_8))
                + token.substring(token.indexOf('.'));
    }

    private static String base64Url(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static byte[] decodeBase64Url(String value) {
        return Base64.getUrlDecoder().decode(value);
    }

    private static String base64UrlText(String value) {
        return base64Url(value.getBytes(StandardCharsets.UTF_8));
    }

    private static String decodeBase64UrlText(String value) {
        return new String(decodeBase64Url(value), StandardCharsets.UTF_8);
    }

    private static KeyPair generatedKeyPair() {
        try {
            return KeyPairGenerator.getInstance(SIGNATURE_ALGORITHM).generateKeyPair();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Ed25519 is not available", e);
        }
    }

    private static byte[] rawSign(PrivateKey privateKey, byte[] message) {
        try {
            var signature = Signature.getInstance(SIGNATURE_ALGORITHM);
            signature.initSign(privateKey);
            signature.update(message);
            return signature.sign();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Ed25519 signing failed", e);
        }
    }

    private static boolean verifySignature(PublicKey publicKey, byte[] message, byte[] signatureBytes) {
        Signature signature;
        try {
            signature = Signature.getInstance(SIGNATURE_ALGORITHM);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Ed25519 is not available", e);
        }
        try {
            signature.initVerify(publicKey);
            signature.update(message);
            return signature.verify(signatureBytes);
        } catch (GeneralSecurityException e) {
            // A malformed signature encoding (not 64 bytes) is an invalid signature, not an error.
            return false;
        }
    }

    /** An Ed25519 private key is a 32-byte seed; the JDK PKCS#8 encoding wraps only this seed. */
    private static byte[] rawSeed(PrivateKey privateKey) {
        return ((EdECPrivateKey) privateKey).getBytes().orElseThrow().clone();
    }

    /** The X.509 SPKI encoding of an Ed25519 public key is 44 bytes and ends in the 32-byte point. */
    private static byte[] rawPublicKey(PublicKey publicKey) {
        var encoded = publicKey.getEncoded();
        if (encoded.length != 44)
            throw new IllegalArgumentException("unexpected Ed25519 public key encoding: " + encoded.length);
        return Arrays.copyOfRange(encoded, encoded.length - 32, encoded.length);
    }

    private static PrivateKey privateKeyFromSeed(byte[] seed) {
        if (seed.length != 32)
            throw new IllegalArgumentException("an Ed25519 seed is 32 bytes: " + seed.length);
        try {
            return KeyFactory.getInstance(SIGNATURE_ALGORITHM)
                    .generatePrivate(new EdECPrivateKeySpec(NamedParameterSpec.ED25519, seed));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Ed25519 is not available", e);
        }
    }

    private static PublicKey publicKeyFromRaw(byte[] raw) {
        if (raw.length != 32)
            throw new IllegalArgumentException("an Ed25519 public key is 32 bytes: " + raw.length);
        // RFC 8032 5.1.2: the 32 bytes are y little-endian with the x sign in bit 255; EdECPoint
        // takes the sign separately and y as a BigInteger.
        boolean xOdd = (raw[31] & 0x80) != 0;
        var yBytes = raw.clone();
        yBytes[31] &= 0x7f;
        var bigEndian = new byte[32];
        for (int i = 0; i < 32; i++)
            bigEndian[i] = yBytes[31 - i];
        var point = new EdECPoint(xOdd, new BigInteger(1, bigEndian));
        try {
            return KeyFactory.getInstance(SIGNATURE_ALGORITHM)
                    .generatePublic(new EdECPublicKeySpec(NamedParameterSpec.ED25519, point));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Ed25519 is not available", e);
        }
    }

    /** The claims payload of one upload permission in the post-upload-id shape of step 2. */
    record Claims(
            UUID uploadId,
            String extension,
            @Nullable String contentType,
            @Nullable Long maxBytes,
            List<String> eagerTransformationNames,
            @Nullable String incomingTransformationName,
            UploadVisibility visibility,
            Instant expiresAt,
            int maxUses,
            boolean webhookEnabled
    ) {
        Claims {
            eagerTransformationNames = List.copyOf(eagerTransformationNames);
        }
    }

    /** The issuer side: mints a token with one private key under one key id. */
    static final class Signer {
        private final String keyId;
        private final PrivateKey privateKey;

        Signer(String keyId, PrivateKey privateKey) {
            this.keyId = keyId;
            this.privateKey = privateKey;
        }

        String sign(Claims claims) {
            var payload = encode(claims, keyId);
            var payload64 = base64Url(payload.getBytes(StandardCharsets.UTF_8));
            var signature = base64Url(rawSign(
                    privateKey, (REQUEST_PREFIX + payload64).getBytes(StandardCharsets.UTF_8)));
            return TOKEN_PREFIX + payload64 + "." + signature;
        }
    }

    /** The media-api side: verifies a token against the configured public keys and the clock. */
    static final class Verifier {
        private final Map<String, PublicKey> publicKeys;
        private final Duration clockSkew;
        private final Clock clock;

        Verifier(Map<String, PublicKey> publicKeys, Duration clockSkew, Clock clock) {
            this.publicKeys = Map.copyOf(publicKeys);
            this.clockSkew = clockSkew;
            this.clock = clock;
        }

        Claims verify(String token) {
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
                payload = decodeBase64UrlText(payload64);
            } catch (IllegalArgumentException e) {
                throw new UploadPermissionDeniedException("the upload permission token is malformed");
            }
            var lines = payload.split("\n", -1);
            if (lines.length != LINE_COUNT || !VERSION.equals(lines[0]))
                throw new UploadPermissionDeniedException("the upload permission token is malformed");
            String keyId;
            try {
                keyId = decodeBase64UrlText(lines[1]);
            } catch (IllegalArgumentException e) {
                throw new UploadPermissionDeniedException("the upload permission token is malformed");
            }
            var publicKey = publicKeys.get(keyId);
            if (publicKey == null)
                throw new UploadPermissionDeniedException("the upload permission token uses an unknown key");
            byte[] signatureBytes;
            try {
                signatureBytes = decodeBase64Url(presentedSignature);
            } catch (IllegalArgumentException e) {
                throw new UploadPermissionDeniedException("the upload permission signature is invalid");
            }
            if (!verifySignature(publicKey,
                    (REQUEST_PREFIX + payload64).getBytes(StandardCharsets.UTF_8), signatureBytes))
                throw new UploadPermissionDeniedException("the upload permission signature is invalid");

            Claims claims;
            try {
                claims = decode(lines);
            } catch (RuntimeException e) {
                throw new UploadPermissionDeniedException("the upload permission claims are invalid");
            }
            if (!claims.expiresAt().isAfter(clock.instant().minus(clockSkew)))
                throw new UploadPermissionExpiredException(
                        "the upload permission expired at " + claims.expiresAt());
            return claims;
        }
    }
}
