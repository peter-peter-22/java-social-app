package com.example.media.api.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.jspecify.annotations.NullMarked;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.Clock;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;

/**
 * Bounds abusive upload floods before the servlet multipart parser reads a body. The filter
 * applies only to POST /api/upload/** and keeps a per-client-IP sliding window plus a process-wide
 * in-flight permit set. The per-user issuance quota lives in the social service; this is the
 * media boundary's flood/duplicate guard and the executable counterpart of a production gateway
 * rate limit.
 *
 * <p>Forwarded addresses are ignored unless the direct peer matches a configured trusted proxy
 * CIDR. This prevents a public caller from spoofing X-Forwarded-For to obtain a fresh bucket.</p>
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 20)
@NullMarked
public class UploadRateLimitFilter extends OncePerRequestFilter {
    private static final int MAX_TRACKED_CLIENTS = 10_000;

    private final boolean enabled;
    private final Duration window;
    private final int maxRequestsPerIp;
    private final int maxInFlight;
    private final List<String> trustedProxyCidrs;
    private final Clock clock;
    private final ConcurrentHashMap<String, WindowCounter> windows = new ConcurrentHashMap<>();
    private final Semaphore inFlight;

    @Autowired
    public UploadRateLimitFilter(
            @Value("${media.upload-protection.enabled:true}") boolean enabled,
            @Value("${media.upload-protection.rate-window:1m}") Duration window,
            @Value("${media.upload-protection.max-requests-per-ip:60}") int maxRequestsPerIp,
            @Value("${media.upload-protection.max-in-flight:16}") int maxInFlight,
            @Value("${media.upload-protection.trusted-proxy-cidrs:}") String trustedProxyCidrs
    ) {
        this(enabled, window, maxRequestsPerIp, maxInFlight, trustedProxyCidrs, Clock.systemUTC());
    }

    UploadRateLimitFilter(
            boolean enabled,
            Duration window,
            int maxRequestsPerIp,
            int maxInFlight,
            String trustedProxyCidrs,
            Clock clock
    ) {
        if (window.isNegative() || window.isZero())
            throw new IllegalArgumentException("media.upload-protection.rate-window must be positive");
        if (maxRequestsPerIp < 1)
            throw new IllegalArgumentException("media.upload-protection.max-requests-per-ip must be positive");
        if (maxInFlight < 1)
            throw new IllegalArgumentException("media.upload-protection.max-in-flight must be positive");
        this.enabled = enabled;
        this.window = window;
        this.maxRequestsPerIp = maxRequestsPerIp;
        this.maxInFlight = maxInFlight;
        this.trustedProxyCidrs = Arrays.stream(trustedProxyCidrs.split(","))
                .map(String::trim).filter(value -> !value.isEmpty()).toList();
        this.clock = clock;
        this.inFlight = new Semaphore(maxInFlight, true);
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !enabled
                || !"POST".equalsIgnoreCase(request.getMethod())
                || !request.getRequestURI().startsWith("/api/upload/");
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain chain
    ) throws ServletException, IOException {
        var key = clientAddress(request) + ":" + request.getRequestURI();
        if (!allow(key)) {
            response.setStatus(429);
            response.setHeader(HttpHeaders.RETRY_AFTER, Long.toString(Math.max(1, window.toSeconds())));
            return;
        }
        if (!inFlight.tryAcquire()) {
            response.setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
            response.setHeader(HttpHeaders.RETRY_AFTER, "1");
            return;
        }
        try {
            chain.doFilter(request, response);
        } finally {
            inFlight.release();
        }
    }

    private boolean allow(String key) {
        var now = clock.millis();
        if (windows.size() > MAX_TRACKED_CLIENTS)
            windows.entrySet().removeIf(entry -> entry.getValue().isExpired(now, window.toMillis()));
        var counter = windows.computeIfAbsent(key, ignored -> new WindowCounter(now));
        synchronized (counter) {
            if (counter.isExpired(now, window.toMillis()))
                counter.reset(now);
            if (counter.count >= maxRequestsPerIp)
                return false;
            counter.count++;
            return true;
        }
    }

    private String clientAddress(HttpServletRequest request) {
        var direct = request.getRemoteAddr();
        if (direct == null || trustedProxyCidrs.isEmpty() || !trusted(direct))
            return direct == null ? "unknown" : direct;
        var forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded == null || forwarded.isBlank())
            return direct;
        return forwarded.split(",", 2)[0].trim();
    }

    private boolean trusted(String address) {
        return trustedProxyCidrs.stream().anyMatch(rule -> matchesCidr(address, rule));
    }

    private static boolean matchesCidr(String address, String rule) {
        try {
            if (!rule.contains("/"))
                return InetAddress.getByName(address).equals(InetAddress.getByName(rule));
            var parts = rule.split("/", 2);
            var network = InetAddress.getByName(parts[0]).getAddress();
            var candidate = InetAddress.getByName(address).getAddress();
            if (network.length != candidate.length)
                return false;
            int prefix = Integer.parseInt(parts[1]);
            for (int i = 0; i < network.length; i++) {
                int bits = Math.min(8, Math.max(0, prefix - i * 8));
                int mask = bits == 0 ? 0 : (0xFF << (8 - bits)) & 0xFF;
                if ((network[i] & mask) != (candidate[i] & mask))
                    return false;
            }
            return true;
        } catch (UnknownHostException | RuntimeException e) {
            return false;
        }
    }

    private static final class WindowCounter {
        private long startMillis;
        private int count;

        private WindowCounter(long startMillis) {
            this.startMillis = startMillis;
        }

        private boolean isExpired(long now, long windowMillis) {
            return now - startMillis >= windowMillis;
        }

        private void reset(long now) {
            startMillis = now;
            count = 0;
        }
    }
}

