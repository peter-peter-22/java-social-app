package com.example.social.api.security;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class AuthenticatedUserMdcFilterTest {

    private static final UUID USER_ID = UUID.randomUUID();

    private final AuthenticatedUserMdcFilter filter = new AuthenticatedUserMdcFilter();

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
        MDC.clear();
    }

    @Test
    void setsTheJwtSubjectAsTheUserIdDuringTheRequestAndClearsItAfterwards() throws Exception {
        var jwt = Jwt.withTokenValue("token")
                .header("alg", "none")
                .subject(USER_ID.toString())
                .claim("email", "user@example.com")
                .build();
        SecurityContextHolder.getContext().setAuthentication(
                new JwtAuthenticationToken(jwt, List.of()));
        var request = new MockHttpServletRequest("GET", "/api/me");
        var response = new MockHttpServletResponse();
        var during = new AtomicReference<String>();

        filter.doFilter(request, response, (servletRequest, servletResponse) ->
                during.set(MDC.get(AuthenticatedUserMdcFilter.USER_ID_MDC_KEY)));

        assertThat(during.get()).isEqualTo(USER_ID.toString());
        assertThat(MDC.get(AuthenticatedUserMdcFilter.USER_ID_MDC_KEY)).isNull();
    }

    @Test
    void leavesAnonymousRequestsWithoutAUserId() throws Exception {
        var request = new MockHttpServletRequest("GET", "/api/posts");
        var response = new MockHttpServletResponse();
        var during = new AtomicReference<String>("unset");

        filter.doFilter(request, response, (servletRequest, servletResponse) ->
                during.set(MDC.get(AuthenticatedUserMdcFilter.USER_ID_MDC_KEY)));

        assertThat(during.get()).isNull();
    }
}
