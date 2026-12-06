package com.example.social.api.security;

import org.jspecify.annotations.NullMarked;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/**
 * The auth settings ({@code social.auth}): the issuer stamped into access tokens, the lifetimes
 * of both tokens, and the RSA private key that signs access tokens.
 *
 * <p>The key is PEM PKCS#8, inline ({@code jwt-private-key}) or at a path
 * ({@code jwt-private-key-path}); exactly one must be set. The matching public key is derived at
 * startup, so there is no second secret to configure and no key server involved. Rotation is a
 * redeploy; the 10-minute access TTL makes the overlap harmless. Tests generate an ephemeral key
 * instead (see the test configuration).</p>
 */
@ConfigurationProperties(prefix = "social.auth")
@NullMarked
public record AuthProperties(
        @DefaultValue("social-api") String issuer,
        @DefaultValue("10m") Duration accessTokenTtl,
        @DefaultValue("30d") Duration refreshTokenTtl,
        String jwtPrivateKey,
        String jwtPrivateKeyPath
) {
    public AuthProperties {
        if (issuer.isBlank()) throw new IllegalArgumentException("social.auth.issuer must not be blank");
        if (accessTokenTtl.isZero() || accessTokenTtl.isNegative())
            throw new IllegalArgumentException("social.auth.access-token-ttl must be positive: " + accessTokenTtl);
        if (refreshTokenTtl.isZero() || refreshTokenTtl.isNegative())
            throw new IllegalArgumentException("social.auth.refresh-token-ttl must be positive: " + refreshTokenTtl);
        var inline = jwtPrivateKey != null && !jwtPrivateKey.isBlank();
        var atPath = jwtPrivateKeyPath != null && !jwtPrivateKeyPath.isBlank();
        if (inline == atPath)
            throw new IllegalArgumentException(
                    "exactly one of social.auth.jwt-private-key and social.auth.jwt-private-key-path must be set");
    }
}
