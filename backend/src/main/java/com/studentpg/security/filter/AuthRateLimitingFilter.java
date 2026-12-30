package com.studentpg.security.filter;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.studentpg.security.util.ClientIpResolver;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Duration;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * In-memory rate limiting filter for authentication, account security,
 * and CAPTCHA issuance endpoints utilizing the existing Caffeine cache.
 * Client IPs are resolved strictly via ClientIpResolver (zero DNS lookups).
 */
@Component
public class AuthRateLimitingFilter extends OncePerRequestFilter {

    private static final Logger logger = LoggerFactory.getLogger(AuthRateLimitingFilter.class);

    private static final Set<String> AUTH_POST_PATHS = Set.of(
            "/api/auth/login",
            "/api/owners/register",
            "/api/owners/verify-registration",
            "/api/owners/resend-registration-otp",
            "/api/owners/verify-email-change",
            "/api/owners/forgot-password",
            "/api/owners/send-otp",
            "/api/owners/request-otp",
            "/api/owners/reset-password"
    );

    private static final String CHANGE_PASSWORD_PATH = "/api/owners/change-password";
    private static final String CAPTCHA_PATH = "/api/public/captcha";

    private final int maxRequests;
    private final int captchaMaxRequests;
    private final long windowMillis;
    private final ClientIpResolver clientIpResolver;
    private final Cache<String, RequestBucket> cache;

    @Autowired
    public AuthRateLimitingFilter(
            @Value("${app.rate-limit.auth.max-requests:10}") int maxRequests,
            @Value("${app.rate-limit.captcha.max-requests:30}") int captchaMaxRequests,
            @Value("${app.rate-limit.auth.window-seconds:60}") long windowSeconds,
            ClientIpResolver clientIpResolver
    ) {
        this.maxRequests = maxRequests;
        this.captchaMaxRequests = captchaMaxRequests;
        this.windowMillis = windowSeconds * 1000L;
        this.clientIpResolver = clientIpResolver;
        this.cache = Caffeine.newBuilder()
                .expireAfterWrite(Duration.ofSeconds(Math.max(120, windowSeconds * 2)))
                .maximumSize(50_000)
                .build();
    }

    public AuthRateLimitingFilter(int maxRequests, long windowSeconds, String trustedProxiesConfig) {
        this(maxRequests, Math.max(maxRequests, 30), windowSeconds, new ClientIpResolver(trustedProxiesConfig));
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {

        String normalizedPath = normalizePath(request.getRequestURI());
        String method = request.getMethod() == null ? "" : request.getMethod().toUpperCase(Locale.ROOT);

        int limit = resolveLimit(method, normalizedPath);
        if (limit > 0) {
            String clientIp = resolveClientIp(request);
            String bucketKey = method + ":" + normalizedPath + ":" + clientIp;

            long now = System.currentTimeMillis();
            RequestBucket bucket = cache.asMap().compute(bucketKey, (k, existing) -> {
                if (existing == null || now > existing.windowExpiresAt) {
                    return new RequestBucket(1, now + windowMillis);
                }
                existing.count.incrementAndGet();
                return existing;
            });

            if (bucket != null && bucket.count.get() > limit) {
                long retryAfterSeconds = Math.max(1, (bucket.windowExpiresAt - now + 999) / 1000);
                logger.warn("Rate limit exceeded on {} {} from IP {} (count: {}). Retry after {}s",
                        method, normalizedPath, clientIp, bucket.count.get(), retryAfterSeconds);

                response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
                response.setHeader("Retry-After", String.valueOf(retryAfterSeconds));
                response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
                response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                response.setCharacterEncoding("UTF-8");
                response.getWriter().write("{\"success\":false,\"status\":429,\"message\":\"Too many requests. Please try again later.\"}");
                return;
            }
        }

        filterChain.doFilter(request, response);
    }

    private int resolveLimit(String method, String normalizedPath) {
        if ("POST".equals(method) && AUTH_POST_PATHS.contains(normalizedPath)) {
            return maxRequests;
        }
        if ("PUT".equals(method) && CHANGE_PASSWORD_PATH.equals(normalizedPath)) {
            return maxRequests;
        }
        if ("GET".equals(method) && CAPTCHA_PATH.equals(normalizedPath)) {
            return captchaMaxRequests;
        }
        return -1;
    }

    /**
     * Normalizes request URI before rate-limit path matching to defeat bypasses via
     * matrix parameters (;foo=bar), repeated slashes (//), trailing slashes, or case.
     */
    public static String normalizePath(String rawUri) {
        if (rawUri == null || rawUri.isBlank()) {
            return "/";
        }
        String path = rawUri;
        int qIdx = path.indexOf('?');
        if (qIdx >= 0) {
            path = path.substring(0, qIdx);
        }
        int fIdx = path.indexOf('#');
        if (fIdx >= 0) {
            path = path.substring(0, fIdx);
        }
        StringBuilder cleaned = new StringBuilder();
        String[] segments = path.split("/");
        for (String seg : segments) {
            if (seg.isEmpty()) {
                continue;
            }
            int semi = seg.indexOf(';');
            String trimmed = semi >= 0 ? seg.substring(0, semi) : seg;
            if (trimmed.isEmpty() || ".".equals(trimmed)) {
                continue;
            }
            if ("..".equals(trimmed)) {
                int lastSlash = cleaned.lastIndexOf("/");
                if (lastSlash >= 0) {
                    cleaned.setLength(lastSlash);
                }
                continue;
            }
            cleaned.append('/').append(trimmed);
        }
        if (cleaned.isEmpty()) {
            return "/";
        }
        return cleaned.toString().toLowerCase(Locale.ROOT);
    }

    public String resolveClientIp(HttpServletRequest request) {
        return clientIpResolver.resolveClientIp(request);
    }

    public boolean isTrustedProxy(String remoteAddr) {
        return clientIpResolver.isTrustedProxy(remoteAddr);
    }

    public void clearCache() {
        cache.invalidateAll();
    }

    private static class RequestBucket {
        final AtomicInteger count;
        final long windowExpiresAt;

        RequestBucket(int initialCount, long windowExpiresAt) {
            this.count = new AtomicInteger(initialCount);
            this.windowExpiresAt = windowExpiresAt;
        }
    }
}
