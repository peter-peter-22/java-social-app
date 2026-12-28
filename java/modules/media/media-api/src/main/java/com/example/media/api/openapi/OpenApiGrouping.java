package com.example.media.api.openapi;

import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.responses.ApiResponse;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springdoc.core.models.GroupedOpenApi;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The audience split of the media API: one group per consumer, one checked-in {@code openapi/*.yaml}
 * per group.
 *
 * <ul>
 *   <li>{@code media-public}: the browser and the future post service — uploads, reads, status.
 *   The only group the TypeScript client (orval) consumes.</li>
 *   <li>{@code media-admin}: the main application backend — permissions, transformations, deletion.</li>
 *   <li>{@code media-internal}: worker callbacks — never given to browsers or other services.</li>
 * </ul>
 */
@Configuration
public class OpenApiGrouping {

    /** The group of the browser-facing endpoints; the orval input. */
    public static final String PUBLIC_GROUP = "media-public";

    /** The group of the backend-only admin endpoints. */
    public static final String ADMIN_GROUP = "media-admin";

    /** The group of the worker callback endpoints. */
    public static final String INTERNAL_GROUP = "media-internal";

    @Bean
    GroupedOpenApi mediaPublicApi() {
        return GroupedOpenApi.builder()
                .group(PUBLIC_GROUP)
                .pathsToMatch("/api/upload/**", "/api/get/**")
                .addOpenApiCustomizer(problemResponses())
                .build();
    }

    @Bean
    GroupedOpenApi mediaAdminApi() {
        return GroupedOpenApi.builder()
                .group(ADMIN_GROUP)
                .pathsToMatch("/api/admin/**")
                .addOpenApiCustomizer(problemResponses())
                .build();
    }

    @Bean
    GroupedOpenApi mediaInternalApi() {
        return GroupedOpenApi.builder()
                .group(INTERNAL_GROUP)
                .pathsToMatch("/api/completion/**")
                .addOpenApiCustomizer(problemResponses())
                .build();
    }

    /**
     * Documents the empty problem answers of {@code ApiExceptionHandler} on every operation.
     * The handler answers with no body, so nothing is added beyond descriptions: only the status
     * carries meaning. Registered once here, not copied per controller.
     */
    private static OpenApiCustomizer problemResponses() {
        return openApi -> {
            for (PathItem item : openApi.getPaths().values()) {
                for (Operation operation : item.readOperations()) {
                    var responses = operation.getResponses();
                    responses.computeIfAbsent("400",
                            key -> new ApiResponse().description(
                                    "Bad input: the request can never succeed as sent."));
                    responses.computeIfAbsent("404",
                            key -> new ApiResponse().description("Unknown upload or variant."));
                    responses.computeIfAbsent("409",
                            key -> new ApiResponse().description("The upload cannot accept this "
                                    + "request in its current state (already finalized, cleaned up, "
                                    + "or the outcome contradicts the committed state)."));
                    responses.computeIfAbsent("500",
                            key -> new ApiResponse().description("Unexpected failure."));
                    ApiResponse forbidden = responses.get("403");
                    if (forbidden != null && forbidden.getDescription() == null) {
                        forbidden.setDescription("Denied credential: well formed but unauthorized. "
                                + "Expired and exhausted permissions are subclasses of this case.");
                    }
                }
            }
        };
    }
}
