package com.example.social.api;

import com.example.cockroach_db.CockroachIntegrationTest;
import com.example.social.api.auth.EmailVerificationSender;
import com.example.social.contract.port.UserRegistry;
import com.example.social.contract.user.UserHandle;
import com.example.social.registry.SocialUserStore;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The expiry path of the two-stage registration: an expired verification token is 401, creates no
 * account or profile, and does not permanently block a fresh registration with the same email and
 * handle. The clock is controlled so the token TTL boundary is deterministic.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(AuthPendingRegistrationExpiryTest.TestClockConfiguration.class)
class AuthPendingRegistrationExpiryTest extends CockroachIntegrationTest {
    private static final String EMAIL = "expiry@example.com";
    private static final String PASSWORD = "correct-horse-12";
    private static final String HANDLE = "expiry_user";
    private static final String USERNAME = "Expiry User";

    @DynamicPropertySource
    static void registerTestKey(DynamicPropertyRegistry registry) {
        TestJwtKeys.register(registry);
    }

    @Autowired
    MockMvc mockMvc;
    @Autowired
    MutableClock clock;
    @Autowired
    SocialUserStore users;
    @Autowired
    UserRegistry profiles;

    @MockitoBean
    EmailVerificationSender emailVerificationSender;

    @Test
    void expiredTokenIsRejectedCreatesNoAccountAndReplacesThePendingRow() throws Exception {
        var start = Instant.parse("2026-12-01T10:00:00Z");
        clock.set(start);
        register().andExpect(status().isCreated());
        String firstToken = captureVerificationToken(1);

        // the pending verification token expires after 24 hours
        clock.set(start.plus(Duration.ofHours(25)));
        mockMvc.perform(post("/api/auth/verify-email")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"" + firstToken + "\"}"))
                .andExpect(status().isUnauthorized());

        // the expired token created no account or profile: login is unknown credentials
        login().andExpect(status().isUnauthorized());
        assertThat(users.findByEmail(EMAIL)).isEmpty();
        assertThat(profiles.findUserByHandle(new UserHandle(HANDLE))).isEmpty();

        // the expired pending row does not block a fresh registration with the same email and handle
        register().andExpect(status().isCreated());
        String secondToken = captureVerificationToken(2);
        assertThat(secondToken).isNotEqualTo(firstToken);

        // the replacement pending registration verifies into the account and profile created only now
        mockMvc.perform(post("/api/auth/verify-email")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"" + secondToken + "\"}"))
                .andExpect(status().isNoContent());
        assertThat(users.findByEmail(EMAIL)).isPresent();
        assertThat(profiles.findUserByHandle(new UserHandle(HANDLE))).isPresent();
        login().andExpect(status().isOk());
    }

    private ResultActions register() throws Exception {
        return mockMvc.perform(post("/api/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"email":"%s","password":"%s","handle":"%s","username":"%s","bio":null}
                        """.formatted(EMAIL, PASSWORD, HANDLE, USERNAME)));
    }

    private ResultActions login() throws Exception {
        return mockMvc.perform(post("/api/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + EMAIL + "\",\"password\":\"" + PASSWORD + "\"}"));
    }

    private String captureVerificationToken(int expectedInvocations) {
        var recipient = ArgumentCaptor.forClass(String.class);
        var token = ArgumentCaptor.forClass(String.class);
        verify(emailVerificationSender, times(expectedInvocations))
                .sendVerification(recipient.capture(), token.capture());
        assertThat(recipient.getAllValues()).containsOnly(EMAIL);
        return token.getAllValues().getLast();
    }

    /** A controllable UTC clock so the test can cross the verification-token TTL boundary. */
    static final class MutableClock extends Clock {
        private Instant instant;

        MutableClock(Instant instant) {
            this.instant = instant;
        }

        void set(Instant instant) {
            this.instant = instant;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class TestClockConfiguration {
        @Bean
        @Primary
        MutableClock mutableClock() {
            return new MutableClock(Instant.parse("2026-12-01T10:00:00Z"));
        }
    }
}