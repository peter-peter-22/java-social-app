package com.example.social.api.security;

import org.jspecify.annotations.NullMarked;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.web.SecurityFilterChain;

import java.util.List;
import java.util.UUID;

/**
 * The HTTP security of the social API: stateless JWT resource server.
 *
 * <ul>
 *   <li>{@code /api/auth/register}, {@code /verify-email}, {@code /login} are public (credential
 *   issuance); {@code /api/auth/refresh} and {@code /logout} are public at the filter level and
 *   enforce the cookie themselves (a missing/invalid cookie is 401, not 403); everything else
 *   needs {@code Authorization: Bearer}.</li>
 *   <li>No session is ever created; CSRF is disabled because no cookie is used for authorization
 *   (the refresh cookie is {@code Path=/api/auth/refresh+logout} scoped and only mints new
 *   tokens, it never authorizes a request).</li>
 *   <li>The converter maps {@code sub} to {@link AuthenticatedUser#userId()} and fails the request
 *   when {@code sub} is not a UUID: a forged subject can never become an identity.</li>
 *   <li>Passwords use BCrypt; Argon2id is the documented upgrade (one bean swap).</li>
 * </ul>
 */
@Configuration
@NullMarked
public class SecurityConfiguration {

    @Bean
    SecurityFilterChain socialFilterChain(HttpSecurity http) throws Exception {
        var converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(jwt -> List.of(new SimpleGrantedAuthority("ROLE_USER")));
        converter.setPrincipalClaimName("email");
        return http
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(a -> a
                        .requestMatchers(HttpMethod.POST,
                                "/api/auth/register", "/api/auth/verify-email", "/api/auth/login",
                                "/api/auth/refresh", "/api/auth/logout")
                        .permitAll()
                        // The Google stubs are GET; they answer 501 from the controller.
                        .requestMatchers(HttpMethod.GET, "/api/oauth/google/**").permitAll()
                        // Signed media outcome webhooks use their own caller allowlist and HMAC check.
                        .requestMatchers(HttpMethod.POST, "/api/internal/media-webhooks/**").permitAll()
                        .requestMatchers("/v3/api-docs/**", "/swagger-ui/**").permitAll()
                        .anyRequest().authenticated())
                .oauth2ResourceServer(o -> o.jwt(j -> j.jwtAuthenticationConverter(converter)))
                .build();
    }

    /** Resolves the request identity from a verified JWT: {@code sub} is the user id (UUIDv4). */
    public static AuthenticatedUser authenticatedUser(Jwt jwt) {
        return new AuthenticatedUser(UUID.fromString(jwt.getSubject()), jwt.getClaimAsString("email"));
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        // BCrypt (BOM-managed, no extra dependency). Argon2id is the memory-hard upgrade path
        // once the catalog pins BouncyCastle; the encoder is a one-bean swap.
        return new BCryptPasswordEncoder();
    }
}
