package com.example.social.api;

import org.springframework.test.context.DynamicPropertyRegistry;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.Base64;

/**
 * The test JWT keys: one RSA pair generated once per JVM. Each test registers it through its own
 * {@code @DynamicPropertySource} (that annotation is only honored on the test class itself, not
 * on an imported configuration), so the production key path ({@code JwtKeysConfiguration}) is
 * exercised unchanged — the app builds its encoder and decoder from this key material.
 */
public final class TestJwtKeys {
    private TestJwtKeys() {
    }

    private static final KeyPair KEY_PAIR = generate();

    /** Publishes the generated private key as the app's key before the context starts. */
    public static void register(DynamicPropertyRegistry registry) {
        var encoded = Base64.getEncoder().encodeToString(KEY_PAIR.getPrivate().getEncoded());
        registry.add("social.auth.jwt-private-key", () -> encoded);
        registry.add("social.auth.jwt-private-key-path", () -> "");
    }

    private static KeyPair generate() {
        try {
            var generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (Exception e) {
            throw new IllegalStateException("RSA is not available", e);
        }
    }
}

