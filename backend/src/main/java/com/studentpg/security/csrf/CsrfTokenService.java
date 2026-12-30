package com.studentpg.security.csrf;

import jakarta.annotation.PostConstruct;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Set;

/**
 * Generates and verifies HMAC-SHA256 signed, session-bound CSRF tokens.
 * Format: <32-hex-nonce>.<expiryEpochSeconds>.<base64url-hmac>
 */
@Service
public class CsrfTokenService {

    public static final String CSRF_COOKIE_NAME = "csrf_token";
    public static final String CSRF_HEADER_NAME = "X-CSRF-Token";
    public static final long CSRF_TOKEN_TTL_SECONDS = 2L * 60L * 60L; // 2 hours
    private static final int MIN_SECRET_BYTES = 32;
    private static final Set<String> WEAK_SECRETS = Set.of(
            "changeme", "secret", "default", "password", "test-secret"
    );

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private static final HexFormat HEX = HexFormat.of();

    @Value("${app.csrf.hmac-secret}")
    private String csrfSecret;

    @Value("${jwt.secret:}")
    private String jwtSecret;

    @Value("${app.otp.hmac-secret:}")
    private String otpSecret;

    private byte[] hmacKey;

    @PostConstruct
    public void init() {
        validateAndInitKey(csrfSecret, jwtSecret, otpSecret);
    }

    public void validateAndInitKey(String secret, String otherJwtSecret, String otherOtpSecret) {
        if (secret == null || secret.isBlank()) {
            throw new IllegalStateException("CSRF_HMAC_SECRET is required and must be configured.");
        }
        String trimmed = secret.trim();
        byte[] rawBytes = trimmed.getBytes(StandardCharsets.UTF_8);
        if (rawBytes.length < MIN_SECRET_BYTES) {
            throw new IllegalStateException("CSRF_HMAC_SECRET must be at least 32 bytes long.");
        }
        if (WEAK_SECRETS.contains(trimmed.toLowerCase(Locale.ROOT))) {
            throw new IllegalStateException("CSRF_HMAC_SECRET must not use a placeholder or weak value.");
        }
        if (otherJwtSecret != null && !otherJwtSecret.isBlank() && trimmed.equals(otherJwtSecret.trim())) {
            throw new IllegalStateException("CSRF_HMAC_SECRET must be distinct from JWT_SECRET.");
        }
        if (otherOtpSecret != null && !otherOtpSecret.isBlank() && trimmed.equals(otherOtpSecret.trim())) {
            throw new IllegalStateException("CSRF_HMAC_SECRET must be distinct from OTP_HMAC_SECRET.");
        }
        // Domain-separated subkey derivation.
        this.hmacKey = hmacSha256(rawBytes, "studentpg-csrf-v1".getBytes(StandardCharsets.UTF_8));
    }

    public String issueToken(HttpServletRequest request) {
        return issueTokenForSession(extractSessionToken(request));
    }

    public String issueTokenForSession(String sessionJwt) {
        if (hmacKey == null) {
            throw new IllegalStateException("CsrfTokenService is not initialized.");
        }
        byte[] nonceBytes = new byte[16];
        SECURE_RANDOM.nextBytes(nonceBytes);
        String nonce = HEX.formatHex(nonceBytes);
        long expiresAt = Instant.now().getEpochSecond() + CSRF_TOKEN_TTL_SECONDS;
        String binding = computeSessionBinding(sessionJwt);
        String sig = computeSignature(nonce, expiresAt, binding);
        return nonce + "." + expiresAt + "." + sig;
    }

    public boolean isValid(HttpServletRequest request, String cookieToken, String headerToken) {
        if (hmacKey == null || cookieToken == null || headerToken == null) {
            return false;
        }
        String c = cookieToken.trim();
        String h = headerToken.trim();
        if (c.isEmpty() || h.isEmpty() || c.length() > 200 || h.length() > 200) {
            return false;
        }
        if (!MessageDigest.isEqual(c.getBytes(StandardCharsets.UTF_8), h.getBytes(StandardCharsets.UTF_8))) {
            return false;
        }
        return verifyTokenForSession(c, extractSessionToken(request));
    }

    public boolean verifyTokenForSession(String token, String sessionJwt) {
        if (hmacKey == null || token == null || token.isBlank()) {
            return false;
        }
        String[] parts = token.trim().split("\\.");
        if (parts.length != 3) {
            return false;
        }
        String nonce = parts[0];
        String expStr = parts[1];
        String sig = parts[2];
        if (!nonce.matches("^[0-9a-f]{32}$") || !expStr.matches("^[0-9]{10,12}$") || sig.isBlank()) {
            return false;
        }
        long expiresAt;
        try {
            expiresAt = Long.parseLong(expStr);
        } catch (NumberFormatException ex) {
            return false;
        }
        long now = Instant.now().getEpochSecond();
        if (now > expiresAt || expiresAt > now + CSRF_TOKEN_TTL_SECONDS + 300L) {
            return false;
        }
        String binding = computeSessionBinding(sessionJwt);
        String expectedSig = computeSignature(nonce, expiresAt, binding);
        return MessageDigest.isEqual(
                expectedSig.getBytes(StandardCharsets.UTF_8),
                sig.getBytes(StandardCharsets.UTF_8)
        );
    }

    public static String extractCookie(HttpServletRequest request, String cookieName) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return null;
        }
        for (Cookie cookie : cookies) {
            if (cookieName.equals(cookie.getName())) {
                String value = cookie.getValue();
                if (value != null && !value.isBlank()) {
                    return value;
                }
            }
        }
        return null;
    }

    public static String extractSessionToken(HttpServletRequest request) {
        String cookieJwt = extractCookie(request, "access_token");
        if (cookieJwt != null && !cookieJwt.isBlank()) {
            return cookieJwt.trim();
        }
        String authHeader = request.getHeader("Authorization");
        if (authHeader != null && authHeader.startsWith("Bearer ")) {
            String bearer = authHeader.substring(7).trim();
            if (!bearer.isBlank()) {
                return bearer;
            }
        }
        return null;
    }

    private String computeSignature(String nonce, long expiresAt, String binding) {
        String payload = nonce + "." + expiresAt + "." + binding;
        byte[] raw = hmacSha256(hmacKey, payload.getBytes(StandardCharsets.UTF_8));
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
    }

    private static String computeSessionBinding(String sessionJwt) {
        if (sessionJwt == null || sessionJwt.isBlank()) {
            return "anon";
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(sessionJwt.trim().getBytes(StandardCharsets.UTF_8));
            return HEX.formatHex(hash);
        } catch (Exception ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    private static byte[] hmacSha256(byte[] key, byte[] data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(data);
        } catch (Exception ex) {
            throw new IllegalStateException("HmacSHA256 unavailable", ex);
        }
    }
}
