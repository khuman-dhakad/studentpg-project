package com.studentpg.modules.auth.controller;

import com.studentpg.modules.auth.dto.request.LoginRequest;
import com.studentpg.modules.auth.dto.response.AuthLoginResult;
import com.studentpg.modules.auth.dto.response.LoginResponse;
import com.studentpg.modules.auth.service.AuthService;
import com.studentpg.modules.owner.dto.response.OwnerProfileResponse;
import com.studentpg.security.csrf.CsrfTokenService;
import com.studentpg.security.util.AuthCookieHelper;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;

import lombok.RequiredArgsConstructor;

import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;

import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.Map;


@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;
    private final AuthCookieHelper authCookieHelper;
    private final CsrfTokenService csrfTokenService;

    @GetMapping("/csrf")
    public ResponseEntity<Map<String, String>> issueCsrfToken(HttpServletRequest request) {
        String csrfToken = csrfTokenService.issueToken(request);
        ResponseCookie csrfCookie = authCookieHelper.buildCsrfCookie(csrfToken);
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, csrfCookie.toString())
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header(HttpHeaders.PRAGMA, "no-cache")
                .header("X-Content-Type-Options", "nosniff")
                .header("X-Frame-Options", "DENY")
                .body(Map.of("csrfToken", csrfToken));
    }

    @PostMapping("/login")
    public ResponseEntity<LoginResponse> login(
            @Valid @RequestBody LoginRequest request
    ) {
        AuthLoginResult result = authService.login(request);

        ResponseCookie accessCookie = authCookieHelper.buildAccessTokenCookie(result.accessToken());
        String csrfToken = csrfTokenService.issueTokenForSession(result.accessToken());
        ResponseCookie csrfCookie = authCookieHelper.buildCsrfCookie(csrfToken);

        LoginResponse response = new LoginResponse(
                "Login successful",
                result.email(),
                result.role()
        );

        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, accessCookie.toString())
                .header(HttpHeaders.SET_COOKIE, csrfCookie.toString())
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header(HttpHeaders.PRAGMA, "no-cache")
                .header("X-Content-Type-Options", "nosniff")
                .header("X-Frame-Options", "DENY")
                .body(response);
    }

    @GetMapping("/session")
    public ResponseEntity<Map<String, Object>> getSession(
            Authentication authentication
    ) {
        if (authentication == null || !authentication.isAuthenticated()) {
            Map<String, Object> response = new LinkedHashMap<>();
            response.put("isAuthenticated", false);
            response.put("user", null);
            response.put("profile", null);

            return ResponseEntity.ok()
                    .header(HttpHeaders.CACHE_CONTROL, "no-store")
                    .header(HttpHeaders.PRAGMA, "no-cache")
                    .header("X-Content-Type-Options", "nosniff")
                    .body(response);
        }

        String email = authentication.getName();
        String role = authentication.getAuthorities()
                .stream()
                .findFirst()
                .map(GrantedAuthority::getAuthority)
                .orElse("ROLE_USER");

        if (role.startsWith("ROLE_")) {
            role = role.substring("ROLE_".length());
        }

        Map<String, Object> user = new LinkedHashMap<>();
        user.put("email", email);
        user.put("role", role);

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("isAuthenticated", true);
        response.put("user", user);

        OwnerProfileResponse profile = "OWNER".equals(role)
                ? authService.getOwnerProfile(email)
                : null;
        response.put("profile", profile);

        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header(HttpHeaders.PRAGMA, "no-cache")
                .header("X-Content-Type-Options", "nosniff")
                .body(response);
    }

    @PostMapping("/logout")
    public ResponseEntity<Map<String, String>> logout() {
        ResponseCookie deleteAccessCookie = authCookieHelper.clearAccessTokenCookie();
        ResponseCookie deleteCsrfCookie = authCookieHelper.clearCsrfCookie();

        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, deleteAccessCookie.toString())
                .header(HttpHeaders.SET_COOKIE, deleteCsrfCookie.toString())
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header(HttpHeaders.PRAGMA, "no-cache")
                .header("X-Content-Type-Options", "nosniff")
                .header("X-Frame-Options", "DENY")
                .body(Map.of("message", "Logout successful"));
    }
}