package com.studentpg.security.util;

import com.studentpg.security.csrf.CsrfTokenService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * Single source of truth for building and expiring authentication and CSRF cookies
 * with consistent host-only (unless explicitly configured), Path=/, SameSite, and Secure flags.
 */
@Component
public class AuthCookieHelper {

    public static final String ACCESS_TOKEN_COOKIE = "access_token";

    private final boolean secureCookie;
    private final String sameSite;
    private final String cookieDomain;
    private final long jwtExpirationMillis;

    public AuthCookieHelper(
            @Value("${app.cookie.secure:true}") boolean secureCookie,
            @Value("${app.cookie.same-site:Lax}") String sameSite,
            @Value("${app.cookie.domain:}") String cookieDomain,
            @Value("${jwt.expiration:86400000}") long jwtExpirationMillis
    ) {
        this.secureCookie = secureCookie;
        this.sameSite = normalizeSameSite(sameSite);
        this.cookieDomain = cookieDomain == null ? "" : cookieDomain.trim();
        this.jwtExpirationMillis = jwtExpirationMillis;
    }

    public ResponseCookie buildAccessTokenCookie(String jwt) {
        return buildCookie(ACCESS_TOKEN_COOKIE, jwt, true, Duration.ofMillis(jwtExpirationMillis));
    }

    public ResponseCookie clearAccessTokenCookie() {
        return buildCookie(ACCESS_TOKEN_COOKIE, "", true, Duration.ZERO);
    }

    public ResponseCookie buildCsrfCookie(String token) {
        // Readable by same-origin client JS for X-CSRF-Token header submission.
        return buildCookie(CsrfTokenService.CSRF_COOKIE_NAME, token, false, Duration.ofSeconds(CsrfTokenService.CSRF_TOKEN_TTL_SECONDS));
    }

    public ResponseCookie clearCsrfCookie() {
        return buildCookie(CsrfTokenService.CSRF_COOKIE_NAME, "", false, Duration.ZERO);
    }

    private ResponseCookie buildCookie(String name, String value, boolean httpOnly, Duration maxAge) {
        ResponseCookie.ResponseCookieBuilder builder = ResponseCookie.from(name, value)
                .httpOnly(httpOnly)
                .secure(secureCookie)
                .sameSite(sameSite)
                .path("/")
                .maxAge(maxAge);
        if (!cookieDomain.isEmpty()) {
            builder.domain(cookieDomain);
        }
        return builder.build();
    }

    private static String normalizeSameSite(String value) {
        if (value == null || value.isBlank()) {
            return "Lax";
        }
        String lower = value.trim().toLowerCase();
        return switch (lower) {
            case "strict" -> "Strict";
            case "none" -> "None";
            default -> "Lax";
        };
    }
}
