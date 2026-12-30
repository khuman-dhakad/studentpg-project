package com.studentpg.security.csrf;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.net.URI;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Defense-in-depth CSRF filter applied to all state-changing HTTP methods
 * (POST, PUT, PATCH, DELETE) with zero broad endpoint or Bearer exemptions.
 *
 * Enforces:
 * 1. Sec-Fetch-Site must be "same-origin" when present.
 * 2. Exact Origin match against app.csrf.allowed-origins (strict Referer origin
 *    fallback when Origin is absent; rejects null, malformed, or missing both).
 * 3. HMAC-SHA256 signed, session-bound CSRF token matching csrf_token cookie
 *    and X-CSRF-Token header.
 */
@Component
public class CsrfProtectionFilter extends OncePerRequestFilter {

    private static final Logger logger = LoggerFactory.getLogger(CsrfProtectionFilter.class);
    private static final Set<String> PROTECTED_METHODS = Set.of("POST", "PUT", "PATCH", "DELETE");

    private final CsrfTokenService csrfTokenService;
    private final Set<String> allowedOrigins;

    public CsrfProtectionFilter(
            CsrfTokenService csrfTokenService,
            @Value("${app.csrf.allowed-origins:${app.cors.allowed-origins:http://localhost:3000,http://127.0.0.1:3000}}") String allowedOriginsConfig
    ) {
        this.csrfTokenService = csrfTokenService;
        this.allowedOrigins = Arrays.stream(allowedOriginsConfig.split(","))
                .map(String::trim)
                .map(s -> s.endsWith("/") ? s.substring(0, s.length() - 1) : s)
                .map(CsrfProtectionFilter::normalizeOrigin)
                .filter(s -> s != null && !s.isBlank())
                .collect(Collectors.toUnmodifiableSet());
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        String method = request.getMethod();
        if (method == null || !PROTECTED_METHODS.contains(method.toUpperCase())) {
            filterChain.doFilter(request, response);
            return;
        }

        // 1. Validate Sec-Fetch-Site if sent by browser.
        String fetchSite = request.getHeader("Sec-Fetch-Site");
        if (fetchSite != null && !fetchSite.isBlank() && !"same-origin".equalsIgnoreCase(fetchSite.trim())) {
            reject(response, "sec_fetch_site", request);
            return;
        }

        // 2. Validate exact Origin (or strict Referer origin fallback when Origin is absent).
        String originHeader = request.getHeader(HttpHeaders.ORIGIN);
        String resolvedOrigin;
        if (originHeader != null && !originHeader.isBlank()) {
            if ("null".equalsIgnoreCase(originHeader.trim())) {
                reject(response, "null_origin", request);
                return;
            }
            resolvedOrigin = normalizeOrigin(originHeader);
        } else {
            String refererHeader = request.getHeader(HttpHeaders.REFERER);
            resolvedOrigin = extractOriginFromReferer(refererHeader);
        }

        if (resolvedOrigin == null || !allowedOrigins.contains(resolvedOrigin)) {
            reject(response, "invalid_origin", request);
            return;
        }

        // 3. Validate signed session-bound CSRF token (cookie == header + HMAC + exp + sessionBinding).
        String cookieToken = CsrfTokenService.extractCookie(request, CsrfTokenService.CSRF_COOKIE_NAME);
        String headerToken = request.getHeader(CsrfTokenService.CSRF_HEADER_NAME);
        if (!csrfTokenService.isValid(request, cookieToken, headerToken)) {
            reject(response, "invalid_csrf_token", request);
            return;
        }

        filterChain.doFilter(request, response);
    }

    static String normalizeOrigin(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            URI uri = URI.create(raw.trim());
            String scheme = uri.getScheme();
            String host = uri.getHost();
            if (scheme == null || host == null || uri.getRawUserInfo() != null) {
                return null;
            }
            String lowerScheme = scheme.toLowerCase();
            if (!"http".equals(lowerScheme) && !"https".equals(lowerScheme)) {
                return null;
            }
            if ((uri.getRawPath() != null && !uri.getRawPath().isEmpty())
                    || uri.getRawQuery() != null
                    || uri.getRawFragment() != null) {
                return null;
            }
            int port = uri.getPort();
            boolean defaultPort = (port == -1)
                    || ("http".equals(lowerScheme) && port == 80)
                    || ("https".equals(lowerScheme) && port == 443);
            String lowerHost = host.toLowerCase();
            return defaultPort ? (lowerScheme + "://" + lowerHost) : (lowerScheme + "://" + lowerHost + ":" + port);
        } catch (Exception ex) {
            return null;
        }
    }

    private static String extractOriginFromReferer(String referer) {
        if (referer == null || referer.isBlank()) {
            return null;
        }
        try {
            URI uri = URI.create(referer.trim());
            String scheme = uri.getScheme();
            String host = uri.getHost();
            if (scheme == null || host == null || uri.getRawUserInfo() != null) {
                return null;
            }
            String lowerScheme = scheme.toLowerCase();
            if (!"http".equals(lowerScheme) && !"https".equals(lowerScheme)) {
                return null;
            }
            int port = uri.getPort();
            boolean defaultPort = (port == -1)
                    || ("http".equals(lowerScheme) && port == 80)
                    || ("https".equals(lowerScheme) && port == 443);
            String lowerHost = host.toLowerCase();
            return defaultPort ? (lowerScheme + "://" + lowerHost) : (lowerScheme + "://" + lowerHost + ":" + port);
        } catch (Exception ex) {
            return null;
        }
    }

    private void reject(HttpServletResponse response, String reasonCode, HttpServletRequest request) throws IOException {
        logger.warn("CSRF check rejected {} {} ({})", request.getMethod(), request.getRequestURI(), reasonCode);
        response.setStatus(HttpStatus.FORBIDDEN.value());
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        response.setHeader(HttpHeaders.PRAGMA, "no-cache");
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        response.getWriter().write("{\"success\":false,\"status\":403,\"message\":\"Request rejected by security policy.\"}");
    }
}
