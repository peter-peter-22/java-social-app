package com.example.social.api;

import com.example.cockroach_db.CockroachIntegrationTest;
import com.example.social.api.auth.AuthService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The auth lifecycle over real HTTP and the real database: register, verify, login, use the JWT,
 * rotate the refresh cookie, detect reuse, log out. One ordered journey (not isolated unit
 * tests), because rotation and theft detection are stateful by design: each step needs the
 * credential the previous step minted.
 */
@SpringBootTest
@AutoConfigureMockMvc
class AuthLifecycleTest extends CockroachIntegrationTest {

    @DynamicPropertySource
    static void registerTestKey(DynamicPropertyRegistry registry) {
        TestJwtKeys.register(registry);
    }


    private static final String EMAIL = "ada@example.com";
    private static final String PASSWORD = "correct-horse-12";

    @Autowired
    MockMvc mockMvc;

    @Test
    void registerVerifyLoginUseRotateDetectReuseLogout() throws Exception {
        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + EMAIL + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isCreated());
        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + EMAIL + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + EMAIL + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + EMAIL + "\",\"password\":\"wrong-password-12\"}"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/auth/verify-email")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"ev1_bogus\"}"))
                .andExpect(status().isUnauthorized());
        String verificationToken = AuthService.lastVerificationTokenForTests();
        org.assertj.core.api.Assertions.assertThat(verificationToken).startsWith("ev1_");
        mockMvc.perform(post("/api/auth/verify-email")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"" + verificationToken + "\"}"))
                .andExpect(status().isNoContent());
        mockMvc.perform(post("/api/auth/verify-email")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"" + verificationToken + "\"}"))
                .andExpect(status().isUnauthorized());
        MvcResult login = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + EMAIL + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        String body = login.getResponse().getContentAsString();
        String accessToken = body.split("\"accessToken\":\"")[1].split("\"")[0];
        String refreshCookie = refreshCookieValue(login);
        org.assertj.core.api.Assertions.assertThat(accessToken.split("\\.")).hasSize(3);
        org.assertj.core.api.Assertions.assertThat(refreshCookie).startsWith("rt1_");
        org.assertj.core.api.Assertions.assertThat(login.getResponse().getHeader(HttpHeaders.SET_COOKIE)).contains("HttpOnly");
        mockMvc.perform(get("/api/auth/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/auth/me")).andExpect(status().isUnauthorized());
        MvcResult rotated = mockMvc.perform(post("/api/auth/refresh").cookie(cookie(refreshCookie)))
                .andExpect(status().isOk())
                .andReturn();
        String rotatedBody = rotated.getResponse().getContentAsString();
        String accessToken2 = rotatedBody.split("\"accessToken\":\"")[1].split("\"")[0];
        String refreshCookie2 = refreshCookieValue(rotated);
        org.assertj.core.api.Assertions.assertThat(accessToken2).isNotEqualTo(accessToken);
        mockMvc.perform(get("/api/auth/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken2))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/auth/refresh").cookie(cookie(refreshCookie)))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/auth/refresh").cookie(cookie(refreshCookie2)))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/auth/refresh")).andExpect(status().isUnauthorized());
        MvcResult login2 = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + EMAIL + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        String refreshCookie3 = refreshCookieValue(login2);
        mockMvc.perform(post("/api/auth/logout").cookie(cookie(refreshCookie3)))
                .andExpect(status().isNoContent());
        mockMvc.perform(post("/api/auth/refresh").cookie(cookie(refreshCookie3)))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/oauth/google/start")).andExpect(status().isNotImplemented());
    }

    private static jakarta.servlet.http.Cookie cookie(String value) {
        return new jakarta.servlet.http.Cookie("refresh_token", value);
    }

    private static String refreshCookieValue(MvcResult result) {
        java.util.List<String> setCookies = result.getResponse().getHeaders(HttpHeaders.SET_COOKIE);
        org.assertj.core.api.Assertions.assertThat(setCookies).isNotEmpty();
        String header = setCookies.get(0);
        return header.substring(header.indexOf('=') + 1, header.indexOf(';'));
    }
}
