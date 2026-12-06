package com.example.social.api.openapi;

import io.swagger.v3.oas.annotations.enums.SecuritySchemeType;
import io.swagger.v3.oas.annotations.security.SecurityScheme;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The shared OpenAPI metadata of the social API: title, version, and the credential model.
 *
 * <p>The access JWT is the only security scheme ({@code Authorization: Bearer}): the refresh
 * token travels in the {@code Cookie} header and is documented inline on {@code /refresh} and
 * {@code /logout}, same as the media download credential's query parameters.</p>
 */
@Configuration
@SecurityScheme(
        name = OpenApiConfig.BEARER_JWT_SCHEME,
        type = SecuritySchemeType.HTTP,
        scheme = "bearer",
        bearerFormat = "JWT",
        description = "The short-lived access JWT from /api/auth/login or /api/auth/refresh.")
public class OpenApiConfig {

    /** The security scheme name of the {@code Authorization: Bearer} access JWT. */
    public static final String BEARER_JWT_SCHEME = "bearerJwt";

    @Bean
    OpenAPI socialOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("Social service API")
                        .version("0.0.1-SNAPSHOT")
                        .description("""
                                Authenticates users and (later) serves posts and the feed. \
                                Auth is JWT-access (memory, Authorization: Bearer) plus opaque \
                                rotating refresh (HttpOnly cookie). Never log either token."""));
    }
}
