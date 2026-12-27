package com.example.media.api.web;

import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class UploadRateLimitFilterTest {
    private static final Instant NOW = Instant.parse("2026-12-27T12:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    @Test
    void rejectsBeyondThePerIpWindowAndIgnoresUntrustedForwardedHeaders() throws Exception {
        var filter = new UploadRateLimitFilter(true, Duration.ofMinutes(1), 2, 10, "", CLOCK);
        var first = request("1.2.3.4");
        var second = request("1.2.3.4");
        var third = request("1.2.3.4");
        third.addHeader("X-Forwarded-For", "9.9.9.9");

        assertThat(perform(filter, first).getStatus()).isEqualTo(200);
        assertThat(perform(filter, second).getStatus()).isEqualTo(200);
        var rejected = perform(filter, third);
        assertThat(rejected.getStatus()).isEqualTo(429);
        assertThat(rejected.getHeader(HttpHeaders.RETRY_AFTER)).isEqualTo("60");
    }

    @Test
    void boundsInFlightUploads() throws Exception {
        var filter = new UploadRateLimitFilter(true, Duration.ofMinutes(1), 10, 1, "", CLOCK);
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        FilterChain blocking = (request, response) -> {
            started.countDown();
            try {
                assertThat(release.await(2, TimeUnit.SECONDS)).isTrue();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        };
        var executor = Executors.newSingleThreadExecutor();
        try {
            var first = executor.submit(() -> perform(filter, request("1.2.3.4"), blocking));
            assertThat(started.await(2, TimeUnit.SECONDS)).isTrue();
            var second = perform(filter, request("1.2.3.5"));
            assertThat(second.getStatus()).isEqualTo(503);
            release.countDown();
            assertThat(first.get(2, TimeUnit.SECONDS).getStatus()).isEqualTo(200);
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void ignoresNonUploadRequests() throws Exception {
        var filter = new UploadRateLimitFilter(true, Duration.ofMinutes(1), 1, 1, "", CLOCK);
        var request = new MockHttpServletRequest("GET", "/api/get/image/x");
        request.setRemoteAddr("1.2.3.4");

        assertThat(perform(filter, request).getStatus()).isEqualTo(200);
    }

    private static MockHttpServletResponse perform(
            UploadRateLimitFilter filter, MockHttpServletRequest request) throws Exception {
        return perform(filter, request, (req, res) -> ((jakarta.servlet.http.HttpServletResponse) res).setStatus(200));
    }

    private static MockHttpServletResponse perform(
            UploadRateLimitFilter filter, MockHttpServletRequest request, FilterChain chain) throws Exception {
        var response = new MockHttpServletResponse();
        filter.doFilter(request, response, chain);
        return response;
    }

    private static MockHttpServletRequest request(String remoteAddress) {
        var request = new MockHttpServletRequest("POST", "/api/upload/image");
        request.setRemoteAddr(remoteAddress);
        return request;
    }
}
