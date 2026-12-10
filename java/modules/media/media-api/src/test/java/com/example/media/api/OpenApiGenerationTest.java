package com.example.media.api;

import com.example.media.api.cleanup.AssetCleanup;
import com.example.media.api.openapi.OpenApiConfig;
import com.example.media.api.openapi.OpenApiGrouping;
import com.example.media.api.read.ReadCacheProperties;
import com.example.media.api.read.ReadOriginal;
import com.example.media.api.read.ReadUploadManifest;
import com.example.media.api.read.ReadVariant;
import com.example.media.api.security.DownloadTokenService;
import com.example.media.api.security.UploadPermissionService;
import com.example.media.api.transformation.RegisterTransformation;
import com.example.media.api.upload.CompleteMediaUpload;
import com.example.media.api.upload.DeleteUpload;
import com.example.media.api.upload.FailMediaUpload;
import com.example.media.api.upload.ReadUploadStatus;
import com.example.media.api.upload.StartImageUpload;
import com.example.media.api.upload.StartRawUpload;
import com.example.media.api.upload.StartVideoUpload;
import com.example.media.api.web.AdminDownloadPermissionController;
import com.example.media.api.web.AdminKeyFilter;
import com.example.media.api.web.AdminTransformationController;
import com.example.media.api.web.AdminUploadController;
import com.example.media.api.web.AdminUploadManifestController;
import com.example.media.api.web.AdminUploadPermissionController;
import com.example.media.api.web.ImageUploadController;
import com.example.media.api.web.MediaReadController;
import com.example.media.api.web.RawUploadController;
import com.example.media.api.web.UploadStatusController;
import com.example.media.api.web.VideoUploadController;
import com.example.media.api.web.WorkerCompletionController;
import com.example.media.api.worker.HttpImageTransformer;
import com.example.media.api.worker.HttpVideoTransformer;
import com.example.media.api.worker.RabbitImageTransformer;
import com.example.media.api.worker.RabbitVideoTransformer;
import com.example.media.contract.port.AssetStore;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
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
 *
 * <p>The test boots only the web slice with mocked use cases, asks springdoc for each audience
 * group at {@code /v3/api-docs/{group}.yaml}, and writes the answers to
 * {@code build/generated/openapi/}. The {@code verifyOpenApi} task (or a manual diff against
 * {@code openapi/}) is the drift lock: the generation test itself always passes once the files
 * are written, and the contract review happens on the committed YAML.
 */
@WebMvcTest(controllers = {
        ImageUploadController.class,
        VideoUploadController.class,
        RawUploadController.class,
        MediaReadController.class,
        UploadStatusController.class,
        AdminTransformationController.class,
        AdminUploadPermissionController.class,
        AdminDownloadPermissionController.class,
        AdminUploadController.class,
        AdminUploadManifestController.class,
        WorkerCompletionController.class
})
@Import({OpenApiConfig.class, OpenApiGrouping.class, AdminKeyFilter.class})
@ImportAutoConfiguration(classes = {
        org.springdoc.core.configuration.SpringDocConfiguration.class,
        org.springdoc.core.properties.SpringDocConfigProperties.class,
        org.springdoc.webmvc.core.configuration.SpringDocWebMvcConfiguration.class,
        org.springdoc.webmvc.core.configuration.MultipleOpenApiSupportConfiguration.class
})
@TestPropertySource(properties = {
        "media.admin-key=test-admin-key",
        "springdoc.api-docs.path=/v3/api-docs"
})
class OpenApiGenerationTest {

    @Autowired
    MockMvc mockMvc;

    @MockitoBean
    StartImageUpload startImageUpload;

    @MockitoBean
    StartVideoUpload startVideoUpload;

    @MockitoBean
    StartRawUpload startRawUpload;

    @MockitoBean
    AssetStore assetStore;

    @MockitoBean
    ReadOriginal readOriginal;

    @MockitoBean
    ReadVariant readVariant;

    @MockitoBean
    ReadUploadStatus readUploadStatus;

    @MockitoBean
    RegisterTransformation registerTransformation;

    @MockitoBean
    UploadPermissionService uploadPermissionService;

    @MockitoBean
    DownloadTokenService downloadTokenService;

    @MockitoBean
    DeleteUpload deleteUpload;

    @MockitoBean
    ReadUploadManifest readUploadManifest;

    @MockitoBean
    ReadCacheProperties cacheProperties;

    // Beans the slice context needs on the classpath but this test never calls.
    @MockitoBean
    CompleteMediaUpload completeMediaUpload;

    @MockitoBean
    FailMediaUpload failMediaUpload;

    @MockitoBean
    AssetCleanup assetCleanup;

    @MockitoBean
    HttpImageTransformer httpImageTransformer;

    @MockitoBean
    HttpVideoTransformer httpVideoTransformer;

    @MockitoBean
    RabbitImageTransformer rabbitImageTransformer;

    @MockitoBean
    RabbitVideoTransformer rabbitVideoTransformer;

    @Test
    void generatesTheCheckedInContract() throws Exception {
        var outputDir = Path.of(System.getProperty("openapi.outputDir", "build/generated/openapi"));
        Files.createDirectories(outputDir);
        writeGroup(outputDir, OpenApiGrouping.PUBLIC_GROUP);
        writeGroup(outputDir, OpenApiGrouping.ADMIN_GROUP);
        writeGroup(outputDir, OpenApiGrouping.INTERNAL_GROUP);

        // The generation must produce the internal group too (worker callbacks are documented,
        // just in their own file); an empty group means the path filter drifted.
        for (var group : new String[]{OpenApiGrouping.PUBLIC_GROUP, OpenApiGrouping.ADMIN_GROUP,
                OpenApiGrouping.INTERNAL_GROUP}) {
            var content = Files.readString(outputDir.resolve(group + ".yaml"), StandardCharsets.UTF_8);
            assertThat(content).contains("openapi: 3.");
            assertThat(content).contains("/api/");
        }
    }

    private void writeGroup(Path outputDir, String group) throws Exception {
        var response = mockMvc.perform(get("/v3/api-docs/" + group))
                .andExpect(status().isOk())
                .andReturn().getResponse();
        var json = response.getContentAsString(StandardCharsets.UTF_8);
        var yaml = io.swagger.v3.core.util.Json.mapper().readTree(json);
        var yamlString = io.swagger.v3.core.util.Yaml.mapper().writeValueAsString(yaml);
        if (!yamlString.startsWith("#")) {
            yamlString = "# The media service OpenAPI contract (" + group + ").\n" + yamlString;
        }
        Files.writeString(outputDir.resolve(group + ".yaml"), yamlString, StandardCharsets.UTF_8);
    }
}
