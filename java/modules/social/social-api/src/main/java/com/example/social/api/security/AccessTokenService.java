package com.example.social.api.security;

import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

/**
 * Mints our own access JWTs: short-lived, signed with the deployment's RSA key, verified by the
 * resource server's decoder. Claims: {@code iss} (this deployment), {@code sub} (user id),
 * {@code email}, {@code scope=ROLE_USER}, {@code iat/exp}, {@code jti}. Provider tokens are never
 * minted here and never accepted as auth: Google tokens are exchanged once at login and discarded.
 */
@Service
@RequiredArgsConstructor
@NullMarked
public class AccessTokenService {
    private final JwtEncoder jwtEncoder;
    private final AuthProperties properties;
    private final Clock clock;

    public IssuedAccessToken issue(UUID userId, String email) {
        var now = clock.instant();
        var expiresAt = now.plus(properties.accessTokenTtl());
        var claims = JwtClaimsSet.builder()
                .issuer(properties.issuer())
                .subject(userId.toString())
                .issuedAt(now)
                .expiresAt(expiresAt)
                .id(UUID.randomUUID().toString())
                .claim("email", email)
                .claim("scope", "ROLE_USER")
                .build();
        var token = jwtEncoder.encode(JwtEncoderParameters.from(claims)).getTokenValue();
        return new IssuedAccessToken(token, expiresAt);
    }

    /** An access token with the absolute expiry the login answer reports to the client. */
    public record IssuedAccessToken(String token, Instant expiresAt) {
    }
}
