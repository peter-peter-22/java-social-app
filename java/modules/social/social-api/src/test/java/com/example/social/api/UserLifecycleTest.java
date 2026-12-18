package com.example.social.api;

import com.example.cockroach_db.CockroachIntegrationTest;
import com.example.social.api.auth.AuthService;
import com.example.social.api.auth.EmailVerificationSender;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The public user read path over the real security filter chain and database. */
@SpringBootTest
@AutoConfigureMockMvc
class UserLifecycleTest extends CockroachIntegrationTest {

    private static final String EMAIL = "grace@example.com";
    private static final String PASSWORD = "correct-horse-12";
    private static final String HANDLE = "grace_hopper";
    private static final String USERNAME = "Grace Hopper";
    private static final String BIO = "Computer scientist";

    @DynamicPropertySource
    static void registerTestKey(DynamicPropertyRegistry registry) {
        TestJwtKeys.register(registry);
    }

    @Autowired
    MockMvc mockMvc;
    @Autowired
    AuthService authService;

    @MockitoBean
    EmailVerificationSender emailVerificationSender;

    @Test
    void readAPublicUserByNormalizedHandle() throws Exception {
        String accessToken = TestAuthFixture.registerVerifyAndLogin(
                authService, emailVerificationSender, EMAIL, PASSWORD, USERNAME, HANDLE, BIO);

        mockMvc.perform(get("/api/users/GRACE_HOPPER").header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").isNotEmpty())
                .andExpect(jsonPath("$.handle").value(HANDLE))
                .andExpect(jsonPath("$.username").value(USERNAME))
                .andExpect(jsonPath("$.bio").value(BIO))
                .andExpect(jsonPath("$.email").doesNotExist());

        mockMvc.perform(get("/api/users/missing").header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isNotFound());

        mockMvc.perform(get("/api/users/ab").header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isBadRequest());

        mockMvc.perform(get("/api/users/" + HANDLE))
                .andExpect(status().isUnauthorized());
    }
}
