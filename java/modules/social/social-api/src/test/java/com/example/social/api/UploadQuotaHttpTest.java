package com.example.social.api;

import com.example.cockroach_db.CockroachIntegrationTest;
import com.example.media.client.MediaAdminClient;
import com.example.media.contract.upload.UploadId;
import com.example.social.api.auth.AuthService;
import com.example.social.api.auth.EmailVerificationSender;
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

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The per-user issuance quota over real HTTP auth and database, with the media boundary mocked. */
@SpringBootTest(properties = {
        "social.upload-quota.max-per-purpose=2",
        "social.upload-quota.max-per-user=2"
})
@AutoConfigureMockMvc
class UploadQuotaHttpTest extends CockroachIntegrationTest {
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
    void rejectsTheThirdIssuanceWith429AndRetryAfter() throws Exception {
        var accessToken = TestAuthFixture.registerVerifyAndLogin(
                authService, emailVerificationSender, "quota-http@example.com",
                "correct-horse-12", "Quota User", "quota_http", null);
        when(media.createUploadPermission(any())).thenAnswer(invocation -> {
            var id = UploadId.generate();
            return new MediaAdminClient.IssuedUploadPermission(
                    id, "up3_secret", Instant.now().plusSeconds(900), 1);
        });

        for (int i = 0; i < 2; i++) {
            mockMvc.perform(post("/api/upload-permissions")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {"purpose":"POST_IMAGE","extension":"jpg","contentType":"image/jpeg"}
                                    """))
                    .andExpect(status().isOk());
        }

        mockMvc.perform(post("/api/upload-permissions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"purpose":"POST_IMAGE","extension":"jpg","contentType":"image/jpeg"}
                                """))
                .andExpect(status().is(429))
                .andExpect(header().exists(HttpHeaders.RETRY_AFTER));
    }
}
