package com.example.social.api;

import com.example.cockroach_db.CockroachIntegrationTest;
import com.example.media.client.MediaAdminClient;
import com.example.media.contract.asset.AssetDeliveryProtocol;
import com.example.media.contract.asset.ImageMetadata;
import com.example.media.contract.manifest.ManifestAsset;
import com.example.media.contract.manifest.ManifestOriginal;
import com.example.media.contract.manifest.UploadManifest;
import com.example.media.contract.upload.UploadVisibility;
import com.example.social.api.auth.AuthService;
import com.example.social.api.auth.EmailVerificationSender;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The post/profile media workflow over real HTTP auth and database, with media mocked at its client boundary. */
@SpringBootTest
@AutoConfigureMockMvc
class MediaLifecycleTest extends CockroachIntegrationTest {
    private static final String EMAIL = "media-lifecycle@example.com";
    private static final String PASSWORD = "correct-horse-12";
    private static final String HANDLE = "media_lifecycle";

    @DynamicPropertySource
    static void registerTestKey(DynamicPropertyRegistry registry) {
        TestJwtKeys.register(registry);
    }

    @Autowired
    MockMvc mockMvc;
    @Autowired
    AuthService authService;

    @MockitoBean
    MediaAdminClient media;

    @MockitoBean
    EmailVerificationSender emailVerificationSender;

    @Test
    void attachesAConfirmedUploadToAPostAndProfile() throws Exception {
        var accessToken = TestAuthFixture.registerVerifyAndLogin(
                authService, emailVerificationSender, EMAIL, PASSWORD, "Media User", HANDLE, null);

        var postPermission = issued("upload_1");
        var profilePermission = issued("avatar_1");
        when(media.createUploadPermission(any())).thenReturn(postPermission, profilePermission);
        when(media.readUploadManifest("upload_1")).thenReturn(manifest("upload_1", postPermission.permissionId()));
        when(media.readUploadManifest("avatar_1")).thenReturn(manifest("avatar_1", profilePermission.permissionId()));

        var permissionResponse = mockMvc.perform(post("/api/upload-permissions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"purpose":"POST_IMAGE","extension":"jpg","contentType":"image/jpeg"}
                                """))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(jsonPath("$.uploadKey").value("upload_1"))
                .andExpect(jsonPath("$.upload.async").value(true))
                .andReturn();
        var postReceiptId = JsonPath.read(
                permissionResponse.getResponse().getContentAsString(), "$.receiptId");

        var created = mockMvc.perform(post("/api/posts")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"text":"with media","attachmentReceiptIds":["%s"]}
                                """.formatted(postReceiptId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.attachments[0].uploadKey").value("upload_1"))
                .andExpect(jsonPath("$.attachments[0].displayFormat").value("IMAGE"))
                .andExpect(jsonPath("$.attachments[0].original.asset.metadata.kind").value("IMAGE"))
                .andReturn();
        var postId = JsonPath.read(created.getResponse().getContentAsString(), "$.id");

        mockMvc.perform(get("/api/posts/" + postId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.attachments[0].uploadKey").value("upload_1"));

        mockMvc.perform(post("/api/posts")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"text":"again","attachmentReceiptIds":["%s"]}
                                """.formatted(postReceiptId)))
                .andExpect(status().isConflict());

        var profilePermissionResponse = mockMvc.perform(post("/api/upload-permissions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"purpose":"PROFILE_PICTURE","extension":"jpg","contentType":"image/jpeg"}
                                """))
                .andExpect(status().isOk())
                .andReturn();
        var profileReceiptId = JsonPath.read(
                profilePermissionResponse.getResponse().getContentAsString(), "$.receiptId");

        mockMvc.perform(patch("/api/users/me/profile")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"username":"Renamed User",
                                 "profilePicture":{"action":"SET","receiptId":"%s"},
                                 "profileBanner":{"action":"CLEAR"}}
                                """.formatted(profileReceiptId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value("Renamed User"))
                .andExpect(jsonPath("$.profilePicture.uploadKey").value("avatar_1"))
                .andExpect(jsonPath("$.profileBanner").isEmpty());

        mockMvc.perform(get("/api/users/" + HANDLE)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value("Renamed User"))
                .andExpect(jsonPath("$.profilePicture.uploadKey").value("avatar_1"));

        verify(media, times(2)).createUploadPermission(any());
        verify(media, times(2)).readUploadManifest(any());
    }

    private static MediaAdminClient.IssuedUploadPermission issued(String uploadKey) {
        return new MediaAdminClient.IssuedUploadPermission(
                UUID.randomUUID().toString(),
                uploadKey,
                "up1_secret",
                Instant.parse("2026-12-10T12:15:00Z"),
                1);
    }

    private static UploadManifest manifest(String uploadKey, String permissionId) {
        var asset = new ManifestAsset(
                "1790000000123", AssetDeliveryProtocol.IMAGE, "image/webp", "webp",
                new ImageMetadata(1200, 800), null);
        return new UploadManifest(
                uploadKey,
                permissionId,
                UploadVisibility.PUBLIC,
                new ManifestOriginal(
                        asset,
                        "post-image-original",
                        "11111111-1111-1111-1111-111111111111"),
                List.of());
    }
}
