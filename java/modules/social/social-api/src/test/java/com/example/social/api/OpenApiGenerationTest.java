package com.example.social.api;

import com.example.social.api.openapi.OpenApiConfig;
import com.example.social.api.openapi.OpenApiGrouping;
import com.example.social.api.post.CreatePost;
import com.example.social.api.post.ReadPost;
import com.example.social.api.media.RequestUploadPermission;
import com.example.social.api.user.ReadUser;
import com.example.social.api.user.UpdateProfile;
import com.example.social.api.web.AuthController;
import com.example.social.api.web.MeController;
import com.example.social.api.web.OAuthController;
import com.example.social.api.web.PostController;
import com.example.social.api.web.SessionController;
import com.example.social.api.web.UploadPermissionController;
import com.example.social.api.web.UserController;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Generates the checked-in OpenAPI contract ({@code openapi/*.yaml}) without infrastructure.
 * The test boots only the web slice with mocked use cases and writes
 * {@code build/generated/openapi/}; {@code verifyOpenApi} diffs it against the checked-in
 * contract. Security is disabled for generation: the YAML carries the schemes regardless.
 */
@WebMvcTest(controllers = {
        AuthController.class,
        SessionController.class,
        MeController.class,
        OAuthController.class,
        PostController.class,
        UserController.class,
        UploadPermissionController.class})
@Import({OpenApiConfig.class, OpenApiGrouping.class,
        org.springdoc.core.configuration.SpringDocConfiguration.class,
        org.springdoc.core.properties.SpringDocConfigProperties.class,
        org.springdoc.webmvc.core.configuration.SpringDocWebMvcConfiguration.class,
        org.springdoc.webmvc.core.configuration.MultipleOpenApiSupportConfiguration.class})
class OpenApiGenerationTest {

    @Autowired
    MockMvc mockMvc;

    @MockitoBean
    com.example.social.api.auth.AuthService authService;

    @MockitoBean
    com.example.social.api.security.AuthProperties authProperties;

    @MockitoBean
    CreatePost createPost;

    @MockitoBean
    ReadPost readPost;

    @MockitoBean
    ReadUser readUser;

    @MockitoBean
    UpdateProfile updateProfile;

    @MockitoBean
    RequestUploadPermission requestUploadPermission;

    @MockitoBean
    com.example.social.contract.port.UploadReceiptRegistry uploadReceiptRegistry;

    @Test
    void generatesTheCheckedInContract() throws Exception {
        var outputDir = Path.of(System.getProperty("openapi.outputDir", "build/generated/openapi"));
        Files.createDirectories(outputDir);
        writeGroup(outputDir, OpenApiGrouping.PUBLIC_GROUP);

        var content = Files.readString(outputDir.resolve(OpenApiGrouping.PUBLIC_GROUP + ".yaml"),
                StandardCharsets.UTF_8);
        assertThat(content).contains("openapi: 3.");
        assertThat(content).contains("/api/auth/login");
        assertThat(content).contains("/api/posts");
        assertThat(content).contains("/api/users/{handle}");
        assertThat(content).contains("bearerJwt");
    }

    private void writeGroup(Path outputDir, String group) throws Exception {
        var response = mockMvc.perform(get("/v3/api-docs/" + group))
                .andExpect(status().isOk())
                .andReturn().getResponse();
        var json = response.getContentAsString(StandardCharsets.UTF_8);
        var yaml = io.swagger.v3.core.util.Json.mapper().readTree(json);
        var yamlString = io.swagger.v3.core.util.Yaml.mapper().writeValueAsString(yaml);
        if (!yamlString.startsWith("#")) {
            yamlString = "# The social service OpenAPI contract (" + group + ").\n" + yamlString;
        }
        Files.writeString(outputDir.resolve(group + ".yaml"), yamlString, StandardCharsets.UTF_8);
    }
}

