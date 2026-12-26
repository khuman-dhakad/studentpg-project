package com.studentpg.security.jwt;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Date;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JwtServiceAlgorithmTest {

    private static final String SECRET_64_BYTES =
            "test-secret-key-for-hs512-unit-tests-that-is-at-least-64-bytes-long-2026";
    private static final String SECRET_45_BYTES =
            "test-secret-key-that-is-at-least-32-bytes-long";

    private JwtService createJwtService(String secret) {
        JwtService jwtService = new JwtService();
        ReflectionTestUtils.setField(jwtService, "secret", secret);
        ReflectionTestUtils.setField(jwtService, "jwtExpiration", 3600000L);
        jwtService.init();
        return jwtService;
    }

    @Test
    void initRejectsSecretsShorterThan64BytesForHs512() {
        JwtService jwtService = new JwtService();
        ReflectionTestUtils.setField(jwtService, "secret", SECRET_45_BYTES);
        ReflectionTestUtils.setField(jwtService, "jwtExpiration", 3600000L);

        assertThrows(IllegalStateException.class, jwtService::init);
    }

    @Test
    void generateTokenAlwaysUsesHs512Header() {
        JwtService jwtService = createJwtService(SECRET_64_BYTES);

        String token = jwtService.generateToken("owner@example.com", 2L);
        String headerJson = new String(
                Base64.getUrlDecoder().decode(token.split("\\.")[0]),
                StandardCharsets.UTF_8
        );

        assertTrue(headerJson.contains("\"alg\":\"HS512\""),
                "Expected HS512 header, got: " + headerJson);
        assertTrue(jwtService.isTokenValid(token, "owner@example.com", 2L));
    }

    @Test
    void isTokenValidRejectsHs256DowngradeTokenEvenWithMatchingSecret() {
        JwtService jwtService = createJwtService(SECRET_64_BYTES);
        SecretKey key = Keys.hmacShaKeyFor(SECRET_64_BYTES.getBytes(StandardCharsets.UTF_8));
        Date now = new Date();
        String hs256Token = Jwts.builder()
                .subject("owner@example.com")
                .claim("tokenVersion", 0L)
                .issuedAt(now)
                .expiration(new Date(now.getTime() + 3600000L))
                .signWith(key, Jwts.SIG.HS256)
                .compact();

        assertFalse(jwtService.isTokenValid(hs256Token, "owner@example.com", 0L));
    }
}
