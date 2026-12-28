package com.example.social.api.security;

import io.opentelemetry.api.trace.Span;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Adds the authenticated user's id (the JWT subject, a UUID) to the MDC and to the current span
 * for the duration of the request. The id comes from the security context created by the JWT
 * resource server; no database lookup is needed. The MDC field is removed in a {@code finally}
 * block because servlet threads are reused.
 */
@Component
@Order(Ordered.LOWEST_PRECEDENCE)
@NullMarked
public class AuthenticatedUserMdcFilter extends OncePerRequestFilter {
    /** The MDC key captured by the OTel Logback appender and queried in Loki/Tempo. */
    public static final String USER_ID_MDC_KEY = "user.id";

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        var userId = authenticatedUserId();
        if (userId != null) {
            MDC.put(USER_ID_MDC_KEY, userId);
            Span.current().setAttribute(USER_ID_MDC_KEY, userId);
        }
        try {
            filterChain.doFilter(request, response);
        } finally {
            MDC.remove(USER_ID_MDC_KEY);
        }
    }

    private static @Nullable String authenticatedUserId() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication instanceof JwtAuthenticationToken jwt && jwt.isAuthenticated())
            return jwt.getToken().getSubject();
        return null;
    }
}
