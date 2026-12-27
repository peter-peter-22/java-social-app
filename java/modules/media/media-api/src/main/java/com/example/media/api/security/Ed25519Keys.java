package com.example.media.api.security;

import java.math.BigInteger;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.NoSuchAlgorithmException;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.EdECPoint;
import java.security.spec.EdECPrivateKeySpec;
import java.security.spec.EdECPublicKeySpec;
import java.security.spec.NamedParameterSpec;

/**
 * The JDK-only Ed25519 primitives of the upload-permission credentials: loading the configured
 * raw key material, signing, and verifying.
 *
 * <p>The key material is the raw RFC 8032 form: a private key is its 32-byte seed and a public key
 * is its 32-byte compressed point, both carried base64 in the configuration. The JDK has no
 * public API to derive the public key from the seed, so the issuer configuration carries both
 * halves and every verifier carries the public keys (current and previous).</p>
 */
final class Ed25519Keys {
    private static final String ALGORITHM = "Ed25519";
    private static final int RAW_KEY_BYTES = 32;

    private Ed25519Keys() {
    }

    /** Loads an Ed25519 private key from its 32-byte seed. */
    static PrivateKey privateKeyFromSeed(byte[] seed) {
        if (seed.length != RAW_KEY_BYTES)
            throw new IllegalArgumentException("an Ed25519 seed is 32 bytes: " + seed.length);
        try {
            return KeyFactory.getInstance(ALGORITHM)
                    .generatePrivate(new EdECPrivateKeySpec(NamedParameterSpec.ED25519, seed));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Ed25519 is not available", e);
        }
    }

    /** Loads an Ed25519 public key from its 32-byte compressed point. */
    static PublicKey publicKeyFromRaw(byte[] raw) {
        if (raw.length != RAW_KEY_BYTES)
            throw new IllegalArgumentException("an Ed25519 public key is 32 bytes: " + raw.length);
        // RFC 8032 5.1.2: the 32 bytes are y little-endian with the x sign in bit 255; EdECPoint
        // takes the sign separately and y as a BigInteger.
        boolean xOdd = (raw[31] & 0x80) != 0;
        var yBytes = raw.clone();
        yBytes[31] &= 0x7f;
        var bigEndian = new byte[RAW_KEY_BYTES];
        for (int i = 0; i < RAW_KEY_BYTES; i++)
            bigEndian[i] = yBytes[RAW_KEY_BYTES - 1 - i];
        var point = new EdECPoint(xOdd, new BigInteger(1, bigEndian));
        try {
            return KeyFactory.getInstance(ALGORITHM)
                    .generatePublic(new EdECPublicKeySpec(NamedParameterSpec.ED25519, point));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Ed25519 is not available", e);
        }
    }

    /** Signs the message and returns the 64 raw signature bytes. */
    static byte[] sign(PrivateKey privateKey, byte[] message) {
        try {
            var signature = Signature.getInstance(ALGORITHM);
            signature.initSign(privateKey);
            signature.update(message);
            return signature.sign();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Ed25519 signing failed", e);
        }
    }

    /** Verifies a raw signature; a malformed signature is an invalid signature, not an error. */
    static boolean verify(PublicKey publicKey, byte[] message, byte[] signatureBytes) {
        Signature signature;
        try {
            signature = Signature.getInstance(ALGORITHM);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Ed25519 is not available", e);
        }
        try {
            signature.initVerify(publicKey);
            signature.update(message);
            return signature.verify(signatureBytes);
        } catch (GeneralSecurityException e) {
            return false;
        }
    }
}