package com.example.media.api.openapi;

import com.example.media.contract.upload.UploadId;
import io.swagger.v3.core.converter.AnnotatedType;
import io.swagger.v3.core.converter.ModelConverter;
import io.swagger.v3.core.converter.ModelConverterContext;
import io.swagger.v3.oas.annotations.enums.SecuritySchemeIn;
import io.swagger.v3.oas.annotations.enums.SecuritySchemeType;
import io.swagger.v3.oas.annotations.security.SecurityScheme;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.JavaType;

import java.util.Iterator;

/**
 * The shared OpenAPI metadata of the media API: title, version, and the credential model.
 *
 * <p>The admin endpoints ({@code /api/admin/**}) take the {@code X-Admin-Key} header (see
 * {@code AdminKeyFilter}); it is the only security scheme. The download credential ({@code e},
 * {@code s}, {@code k} query parameters) is not a scheme: it authorizes one file version of one
 * upload row, so every read operation documents the three parameters inline.
 */
@Configuration
@SecurityScheme(
        name = OpenApiConfig.ADMIN_KEY_SCHEME,
        type = SecuritySchemeType.APIKEY,
        in = SecuritySchemeIn.HEADER,
        paramName = "X-Admin-Key",
        description = "The static key of the admin endpoints. Compared in constant time; a blank key fails startup.")
public class OpenApiConfig {

    /** The security scheme name of the {@code X-Admin-Key} header. */
    public static final String ADMIN_KEY_SCHEME = "adminKey";

    @Bean
    OpenAPI mediaOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("Media service API")
                        .version("0.0.1-SNAPSHOT")
                        .description("""
                                Uploads images, videos, and raw files, transforms them through a \
                                worker, and serves the originals and named variants. \
                                The read URLs are immutable per upload version; the download \
                                credential travels in the `e`, `s`, `k` query parameters and \
                                never in a header. Never log the query string."""));
    }

    /**
     * Describes the contract's {@link UploadId} with its wire shape: one UUID string, never the
     * object wrapping the value. The JSON shape is pinned by the {@code UploadIdMixin} of
     * {@code media-json}; Springdoc reflects the domain record directly, so the schema is mapped
     * here. Springdoc hands the converter a Jackson type for a property (a {@code JavaType}) or the
     * plain class for a top-level type, so both are recognized.
     */
    @Bean
    ModelConverter uploadIdSchema() {
        return new ModelConverter() {
            @Override
            public Schema resolve(AnnotatedType type, ModelConverterContext context, Iterator<ModelConverter> chain) {
                if (isUploadId(type.getType())) {
                    var schema = new StringSchema();
                    schema.setFormat("uuid");
                    return schema;
                }
                return chain.hasNext() ? chain.next().resolve(type, context, chain) : null;
            }
        };
    }

    private static boolean isUploadId(@Nullable Object type) {
        if (type instanceof Class<?> typeClass)
            return UploadId.class.equals(typeClass);
        if (type instanceof JavaType javaType)
            return UploadId.class.equals(javaType.getRawClass());
        return false;
    }
}
