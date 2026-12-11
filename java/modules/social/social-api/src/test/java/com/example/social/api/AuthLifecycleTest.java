package com.example.social.api;

import com.example.cockroach_db.CockroachIntegrationTest;
import com.example.social.api.auth.AuthService;
import com.jayway.jsonpath.JsonPath;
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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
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
    private static final String HANDLE = "ada";
    private static final String USERNAME = "Ada Lovelace";
    private static final String BIO = "Computing pioneer";

    @Autowired
    MockMvc mockMvc;

    @Test
    void registerVerifyLoginUseRotateDetectReuseLogout() throws Exception {
        // register a new user
        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(registerBody(EMAIL, HANDLE)))
                .andExpect(status().isCreated());
        // registering again with the same email should fail
        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(registerBody(EMAIL, HANDLE)))
                .andExpect(status().isBadRequest());
        // a different email with the same handle should fail
        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(registerBody("other@example.com", HANDLE)))
                .andExpect(status().isBadRequest());
        // login before verifying the email should fail
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + EMAIL + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isForbidden());
        // login with wrong password should fail
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + EMAIL + "\",\"password\":\"wrong-password-12\"}"))
                .andExpect(status().isUnauthorized());
        // verifying the email with the wrong verification token should fail
        mockMvc.perform(post("/api/auth/verify-email")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"ev1_bogus\"}"))
                .andExpect(status().isUnauthorized());
        // verifying with the right verification token should be successful
        String verificationToken = AuthService.lastVerificationTokenForTests();
        org.assertj.core.api.Assertions.assertThat(verificationToken).startsWith("ev1_");
        mockMvc.perform(post("/api/auth/verify-email")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"" + verificationToken + "\"}"))
                .andExpect(status().isNoContent());
        // verifying the email again should fail
        mockMvc.perform(post("/api/auth/verify-email")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"" + verificationToken + "\"}"))
                .andExpect(status().isUnauthorized());
        // login with verified email should work
        MvcResult login = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + EMAIL + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        // check the tokens and their cookies
        String body = login.getResponse().getContentAsString();
        String accessToken = JsonPath.read(body, "$.accessToken");
        String refreshCookie = refreshCookieValue(login);
        org.assertj.core.api.Assertions.assertThat(accessToken.split("\\.")).hasSize(3);
        org.assertj.core.api.Assertions.assertThat(refreshCookie).startsWith("rt1_");
        org.assertj.core.api.Assertions.assertThat(login.getResponse().getHeader(HttpHeaders.SET_COOKIE)).contains("HttpOnly");
        // the access token should authorize
        mockMvc.perform(get("/api/auth/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isOk());
        // the registered user is exposed through the reusable public profile view
        mockMvc.perform(get("/api/users/" + HANDLE).header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.handle").value(HANDLE))
                .andExpect(jsonPath("$.username").value(USERNAME))
                .andExpect(jsonPath("$.bio").value(BIO))
                .andExpect(jsonPath("$.email").doesNotExist());
        // accessing a private page without the access token should fail
        mockMvc.perform(get("/api/auth/me")).andExpect(status().isUnauthorized());
        // getting a new access token with the refresh token should work
        MvcResult rotated = mockMvc.perform(post("/api/auth/refresh").cookie(cookie(refreshCookie)))
                .andExpect(status().isOk())
                .andReturn();
        // check the new access and refresh tokens
        String rotatedBody = rotated.getResponse().getContentAsString();
        String accessToken2 = JsonPath.read(rotatedBody, "$.accessToken");
        String refreshCookie2 = refreshCookieValue(rotated);
        org.assertj.core.api.Assertions.assertThat(accessToken2).isNotEqualTo(accessToken);
        // the new access token should authorize
        mockMvc.perform(get("/api/auth/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken2))
                .andExpect(status().isOk());
        // reusing the old refresh token should fail
        mockMvc.perform(post("/api/auth/refresh").cookie(cookie(refreshCookie)))
                .andExpect(status().isUnauthorized());
        // the reuse attempt should revoke all refresh tokens, the new refresh token should fail now
        mockMvc.perform(post("/api/auth/refresh").cookie(cookie(refreshCookie2)))
                .andExpect(status().isUnauthorized());
        // rotating the refresh token without providing any refresh token should fail
        mockMvc.perform(post("/api/auth/refresh")).andExpect(status().isUnauthorized());
        MvcResult login2 = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + EMAIL + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        // logout should revoke the refresh token
        String refreshCookie3 = refreshCookieValue(login2);
        mockMvc.perform(post("/api/auth/logout").cookie(cookie(refreshCookie3)))
                .andExpect(status().isNoContent());
        mockMvc.perform(post("/api/auth/refresh").cookie(cookie(refreshCookie3)))
                .andExpect(status().isUnauthorized());
        // the placeholder google auth endpoint should return 501 not implemented
        mockMvc.perform(get("/api/oauth/google/start")).andExpect(status().isNotImplemented());
    }

    private static String registerBody(String email, String handle) {
        return """
                {"email":"%s","password":"%s","handle":"%s","username":"%s","bio":"%s"}
                """.formatted(email, PASSWORD, handle, USERNAME, BIO);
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
