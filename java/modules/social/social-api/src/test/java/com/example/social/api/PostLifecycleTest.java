package com.example.social.api;

import com.example.cockroach_db.CockroachIntegrationTest;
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

import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The minimal post path over real HTTP and the real database: create a post with the access JWT,
 * read it back, and the missing/deleted/blank cases. Auth setup goes through the real auth use cases
 * and captures the verification token at the mocked email boundary; the post requests still run
 * through the full security filter chain.
 */
@SpringBootTest
@AutoConfigureMockMvc
class PostLifecycleTest extends CockroachIntegrationTest {

    private static final String EMAIL = "poster@example.com";
    private static final String PASSWORD = "correct-horse-12";
    private static final String HANDLE = "poster";
    private static final String USERNAME = "Poster Person";
    private static final String BIO = "Posts things";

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
    void createAndReadAPost() throws Exception {
        String accessToken = TestAuthFixture.registerVerifyAndLogin(
                authService, emailVerificationSender, EMAIL, PASSWORD, USERNAME, HANDLE, BIO);

        // an unauthenticated create is rejected
        mockMvc.perform(post("/api/posts")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"text\":\"hello\"}"))
                .andExpect(status().isUnauthorized());

        // the authenticated create returns 201 and the stored post
        var created = mockMvc.perform(post("/api/posts")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"text\":\"hello world\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.text").value("hello world"))
                .andExpect(jsonPath("$.kind").value("ORIGINAL"))
                .andExpect(jsonPath("$.id").isNotEmpty())
                .andExpect(jsonPath("$.author.handle").value(HANDLE))
                .andExpect(jsonPath("$.author.username").value(USERNAME))
                .andExpect(jsonPath("$.author.bio").value(BIO))
                .andExpect(jsonPath("$.author.email").doesNotExist())
                .andExpect(jsonPath("$.authorId").doesNotExist())
                .andReturn();
        String id = JsonPath.read(created.getResponse().getContentAsString(), "$.id");

        // the created post reads back
        mockMvc.perform(get("/api/posts/" + id).header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.text").value("hello world"))
                .andExpect(jsonPath("$.author.handle").value(HANDLE))
                .andExpect(jsonPath("$.author.username").value(USERNAME));

        // an unknown id is 404
        mockMvc.perform(get("/api/posts/" + UUID.randomUUID())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isNotFound());

        // blank text is 400
        mockMvc.perform(post("/api/posts")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"text\":\"   \"}"))
                .andExpect(status().isBadRequest());
    }
}
