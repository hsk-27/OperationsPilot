package com.operationspilot.identity.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.net.URI;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
public class RateLimitingFilter extends OncePerRequestFilter {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final Map<String, RequestBucket> ipBuckets = new ConcurrentHashMap<>();

    private static final long WINDOW_MS = 60_000;
    private static final int MAX_BUCKET_ENTRIES = 5_000;

    @Value("${operationspilot.security.trust-proxy-headers:false}")
    private boolean trustProxyHeaders;

    @Value("${operationspilot.security.rate-limit.auth-per-minute:60}")
    private int authLimitPerMinute = 60;

    @Value("${operationspilot.security.rate-limit.refresh-per-minute:60}")
    private int refreshLimitPerMinute = 60;

    @Value("${operationspilot.security.rate-limit.integration-test-per-minute:20}")
    private int integrationTestLimitPerMinute = 20;

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String path = request.getRequestURI();
        RateRule rule = matchRule(path, request.getMethod());

        if (rule != null) {
            String bucketKey = rule.group() + ":" + getClientIp(request);
            long now = System.currentTimeMillis();

            if (ipBuckets.size() > MAX_BUCKET_ENTRIES) {
                ipBuckets.entrySet().removeIf(entry -> now - entry.getValue().windowStart() > WINDOW_MS);
            }

            RequestBucket bucket = ipBuckets.compute(bucketKey, (k, existing) -> {
                if (existing == null || now - existing.windowStart > WINDOW_MS) {
                    return new RequestBucket(now, new AtomicInteger(1));
                }
                existing.counter.incrementAndGet();
                return existing;
            });

            if (bucket.counter.get() > rule.maxRequests()) {
                response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
                response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
                response.setHeader("Retry-After", "60");

                ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                        HttpStatus.TOO_MANY_REQUESTS,
                        rule.detailMessage()
                );
                problem.setTitle("Rate Limit Exceeded");
                problem.setType(URI.create("https://operationspilot.io/errors/rate-limit-exceeded"));
                problem.setProperty("timestamp", Instant.now().toString());

                response.getWriter().write(objectMapper.writeValueAsString(problem));
                return;
            }
        }

        filterChain.doFilter(request, response);
    }

    private RateRule matchRule(String path, String method) {
        if (path == null) {
            return null;
        }
        if (path.startsWith("/api/v1/auth/login")
                || path.startsWith("/api/v1/auth/register")
                || path.startsWith("/api/v1/auth/guest")) {
            return new RateRule("auth", authLimitPerMinute,
                    "Too many authentication requests from this IP. Please wait before trying again.");
        }
        if (path.startsWith("/api/v1/auth/refresh")) {
            return new RateRule("refresh", refreshLimitPerMinute,
                    "Too many session refresh requests from this IP. Please wait before trying again.");
        }
        if ("POST".equalsIgnoreCase(method)
                && path.startsWith("/api/v1/integrations/")
                && path.endsWith("/test")) {
            return new RateRule("integration-test", integrationTestLimitPerMinute,
                    "Too many integration connectivity probe requests. Please wait before retrying.");
        }
        return null;
    }

    public void clearBuckets() {
        ipBuckets.clear();
    }

    private String getClientIp(HttpServletRequest request) {
        if (trustProxyHeaders) {
            String xf = request.getHeader("X-Forwarded-For");
            if (xf != null && !xf.isBlank()) {
                return xf.split(",")[0].trim();
            }
        }
        return request.getRemoteAddr();
    }

    private record RateRule(String group, int maxRequests, String detailMessage) {}
    private record RequestBucket(long windowStart, AtomicInteger counter) {}
}
