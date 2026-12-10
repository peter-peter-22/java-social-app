package com.example.social.api.openapi;

import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.responses.ApiResponse;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springdoc.core.models.GroupedOpenApi;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The audience split of the social API: one group, one checked-in {@code openapi/*.yaml}. The
 * minimal plan has no admin/internal split yet; the groups grow with the feed endpoints.
 */
@Configuration
public class OpenApiGrouping {

    /** The public group: auth, users, posts, and (later) the feed. */
    public static final String PUBLIC_GROUP = "social-public";

    @Bean
    GroupedOpenApi socialPublicApi() {
        return GroupedOpenApi.builder()
                .group(PUBLIC_GROUP)
                .pathsToMatch(
                        "/api/auth/**", "/api/oauth/**", "/api/users/**", "/api/posts/**",
                        "/api/upload-permissions/**")
                .addOpenApiCustomizer(problemResponses())
                .build();
    }

    /**
     * Documents the empty problem answers of {@link com.example.social.api.web.ApiExceptionHandler}
     * on every operation. The handler answers with no body, so nothing is added beyond
     * descriptions: only the status carries meaning. Registered once here, not copied per
     * controller.
     */
    private static OpenApiCustomizer problemResponses() {
        return openApi -> {
            for (PathItem item : openApi.getPaths().values()) {
                for (Operation operation : item.readOperations()) {
                    var responses = operation.getResponses();
                    responses.computeIfAbsent("400",
                            key -> new ApiResponse().description(
                                    "Bad input: the request can never succeed as sent."));
                    responses.computeIfAbsent("401",
                            key -> new ApiResponse().description(
                                    "Missing or unusable credential."));
                    responses.computeIfAbsent("403",
                            key -> new ApiResponse().description(
                                    "Unverified email on login; well formed but not yet authorized."));
                    responses.computeIfAbsent("500",
                            key -> new ApiResponse().description("Unexpected failure."));
                }
            }
        };
    }
}

