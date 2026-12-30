package com.studentpg.security;

import com.studentpg.common.util.ImageValidator;
import com.studentpg.infrastructure.cloudinary.CloudinaryService;
import com.studentpg.modules.admin.controller.OwnerVerificationAdminController;
import com.studentpg.modules.admin.service.AdminService;
import com.studentpg.modules.app.controller.ContactController;
import com.studentpg.modules.auth.controller.AuthController;
import com.studentpg.modules.auth.dto.request.LoginRequest;
import com.studentpg.modules.auth.dto.response.AuthLoginResult;
import com.studentpg.modules.auth.service.AuthService;
import com.studentpg.modules.owner.controller.OwnerController;
import com.studentpg.modules.owner.dto.request.ChangePasswordRequest;
import com.studentpg.modules.owner.dto.request.VerifyEmailChangeRequest;
import com.studentpg.modules.owner.dto.response.OwnerProfileResponse;
import com.studentpg.modules.owner.service.OwnerService;
import com.studentpg.security.csrf.CsrfProtectionFilter;
import com.studentpg.security.csrf.CsrfTokenService;
import com.studentpg.security.filter.AuthRateLimitingFilter;
import com.studentpg.security.jwt.JwtService;
import com.studentpg.security.util.AuthCookieHelper;
import com.studentpg.security.util.ClientIpResolver;
import jakarta.servlet.FilterChain;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class Batch4ProxyCsrfCookieSecurityTest {

    private static final String PROXY_SECRET = "batch4-test-internal-proxy-secret-32-bytes-minimum-2026";
    private static final String CSRF_SECRET = "batch4-test-csrf-hmac-secret-32-bytes-minimum-2026";
    private static final String JWT_SECRET = "batch4-test-jwt-secret-distinct-and-long-enough-for-hs512-2026";
    private static final String OTP_SECRET = "batch4-test-otp-secret-distinct-and-long-enough-for-hmac-2026";

    private CsrfTokenService newCsrfService() {
        CsrfTokenService service = new CsrfTokenService();
        service.validateAndInitKey(CSRF_SECRET, JWT_SECRET, OTP_SECRET);
        return service;
    }

    // ------------------------------------------------------------------
    // 1. Trusted Proxy & Zero-DNS ClientIpResolver
    // ------------------------------------------------------------------

    @Test
    void clientIpResolverIgnoresSpoofedHeadersFromUntrustedDirectPeer() {
        ClientIpResolver resolver = new ClientIpResolver("127.0.0.1/32,::1/128", PROXY_SECRET);

        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/auth/login");
        req.setRemoteAddr("198.51.100.7");
        req.addHeader("X-Forwarded-For", "203.0.113.10");
        req.addHeader("X-Real-IP", "203.0.113.11");
        req.addHeader("Forwarded", "for=203.0.113.12");

        assertThat(resolver.resolveClientIp(req)).isEqualTo("198.51.100.7");
    }

    @Test
    void clientIpResolverAcceptsSingleIpLiteralWithValidInternalProxySecret() {
        ClientIpResolver resolver = new ClientIpResolver("127.0.0.1/32", PROXY_SECRET);

        MockHttpServletRequest v4 = new MockHttpServletRequest("POST", "/api/auth/login");
        v4.setRemoteAddr("198.51.100.99");
        v4.addHeader(ClientIpResolver.INTERNAL_PROXY_SECRET_HEADER, PROXY_SECRET);
        v4.addHeader(ClientIpResolver.VERIFIED_CLIENT_IP_HEADER, "203.0.113.42");
        v4.addHeader("X-Forwarded-For", "192.0.2.1"); // ignored in proxy-secret mode
        assertThat(resolver.resolveClientIp(v4)).isEqualTo("203.0.113.42");

        MockHttpServletRequest v6 = new MockHttpServletRequest("POST", "/api/auth/login");
        v6.setRemoteAddr("198.51.100.99");
        v6.addHeader(ClientIpResolver.INTERNAL_PROXY_SECRET_HEADER, PROXY_SECRET);
        v6.addHeader(ClientIpResolver.VERIFIED_CLIENT_IP_HEADER, "[2001:db8::1]");
        assertThat(resolver.resolveClientIp(v6)).isEqualTo("2001:db8:0:0:0:0:0:1");

        MockHttpServletRequest mapped = new MockHttpServletRequest("POST", "/api/auth/login");
        mapped.setRemoteAddr("198.51.100.99");
        mapped.addHeader(ClientIpResolver.INTERNAL_PROXY_SECRET_HEADER, PROXY_SECRET);
        mapped.addHeader(ClientIpResolver.VERIFIED_CLIENT_IP_HEADER, "::ffff:203.0.113.5");
        assertThat(resolver.resolveClientIp(mapped)).isEqualTo("203.0.113.5");
    }

    @Test
    void clientIpResolverRejectsInvalidAmbiguousSecretMalformedAndMultiValueHeaders() {
        ClientIpResolver resolver = new ClientIpResolver("127.0.0.1/32", PROXY_SECRET);

        // Wrong secret from trusted CIDR must STILL ignore all forwarding headers.
        MockHttpServletRequest wrongSecret = new MockHttpServletRequest("POST", "/api/auth/login");
        wrongSecret.setRemoteAddr("127.0.0.1");
        wrongSecret.addHeader(ClientIpResolver.INTERNAL_PROXY_SECRET_HEADER, "wrong-secret-value-at-least-32-bytes-long-000");
        wrongSecret.addHeader(ClientIpResolver.VERIFIED_CLIENT_IP_HEADER, "203.0.113.42");
        wrongSecret.addHeader("X-Forwarded-For", "203.0.113.99");
        assertThat(resolver.resolveClientIp(wrongSecret)).isEqualTo("127.0.0.1");

        // Duplicate proxy secret header is ambiguous -> rejected.
        MockHttpServletRequest dupSecret = new MockHttpServletRequest("POST", "/api/auth/login");
        dupSecret.setRemoteAddr("127.0.0.1");
        dupSecret.addHeader(ClientIpResolver.INTERNAL_PROXY_SECRET_HEADER, PROXY_SECRET);
        dupSecret.addHeader(ClientIpResolver.INTERNAL_PROXY_SECRET_HEADER, PROXY_SECRET);
        dupSecret.addHeader(ClientIpResolver.VERIFIED_CLIENT_IP_HEADER, "203.0.113.42");
        assertThat(resolver.resolveClientIp(dupSecret)).isEqualTo("127.0.0.1");

        // Multi-value X-Client-IP is rejected.
        MockHttpServletRequest multiIp = new MockHttpServletRequest("POST", "/api/auth/login");
        multiIp.setRemoteAddr("198.51.100.99");
        multiIp.addHeader(ClientIpResolver.INTERNAL_PROXY_SECRET_HEADER, PROXY_SECRET);
        multiIp.addHeader(ClientIpResolver.VERIFIED_CLIENT_IP_HEADER, "203.0.113.1, 203.0.113.2");
        assertThat(resolver.resolveClientIp(multiIp)).isEqualTo("198.51.100.99");

        // Hostname must be rejected without DNS lookup.
        MockHttpServletRequest hostname = new MockHttpServletRequest("POST", "/api/auth/login");
        hostname.setRemoteAddr("198.51.100.99");
        hostname.addHeader(ClientIpResolver.INTERNAL_PROXY_SECRET_HEADER, PROXY_SECRET);
        hostname.addHeader(ClientIpResolver.VERIFIED_CLIENT_IP_HEADER, "evil.example.com");
        assertThat(resolver.resolveClientIp(hostname)).isEqualTo("198.51.100.99");

        // Wildcard CIDRs and hostnames in trusted proxy config must be ignored.
        ClientIpResolver wildcard = new ClientIpResolver("0.0.0.0/0,::/0,proxy.internal,172.20.0.0/16", "");
        assertThat(wildcard.isTrustedProxy("198.51.100.5")).isFalse();
        assertThat(wildcard.isTrustedProxy("172.20.0.10")).isTrue();
        assertThat(ClientIpResolver.parseIpLiteral("proxy.internal")).isNull();
        assertThat(ClientIpResolver.parseIpLiteral("01.02.03.04")).isNull();
    }

    @Test
    void clientIpResolverIgnoresForwardedAndXRealIpAndCanonicalizesIpv6() {
        ClientIpResolver resolver = new ClientIpResolver("172.20.0.0/16,::1/128", "");

        MockHttpServletRequest trusted = new MockHttpServletRequest("POST", "/api/auth/login");
        trusted.setRemoteAddr("172.20.0.2");
        trusted.addHeader("Forwarded", "for=198.51.100.5");
        trusted.addHeader("X-Real-IP", "198.51.100.6");
        trusted.addHeader("X-Forwarded-For", "192.0.2.1, 203.0.113.88, 172.20.0.3");
        assertThat(resolver.resolveClientIp(trusted)).isEqualTo("203.0.113.88");

        // Malformed hop inside XFF fails closed to peer IP.
        MockHttpServletRequest malformed = new MockHttpServletRequest("POST", "/api/auth/login");
        malformed.setRemoteAddr("172.20.0.2");
        malformed.addHeader("X-Forwarded-For", "203.0.113.88, bad-host");
        assertThat(resolver.resolveClientIp(malformed)).isEqualTo("172.20.0.2");

        assertThat(ClientIpResolver.parseIpLiteral("::1").canonical())
                .isEqualTo(ClientIpResolver.parseIpLiteral("0:0:0:0:0:0:0:1").canonical());
    }

    // ------------------------------------------------------------------
    // 2. Rate Limiter Path Normalization & New Endpoints
    // ------------------------------------------------------------------

    @Test
    void rateLimiterBlocksPathNormalizationBypassesCaptchaAndChangePassword() throws Exception {
        ClientIpResolver resolver = new ClientIpResolver("127.0.0.1/32", PROXY_SECRET);
        AuthRateLimitingFilter filter = new AuthRateLimitingFilter(2, 2, 60, resolver);
        FilterChain chain = mock(FilterChain.class);

        String[] loginVariants = {
                "/api/auth/login",
                "/api/auth/login/",
                "//api//auth//login;jsessionid=abc",
                "/API/AUTH/LOGIN"
        };
        int allowed = 0;
        int blocked = 0;
        for (String uri : loginVariants) {
            MockHttpServletRequest req = new MockHttpServletRequest("POST", uri);
            req.setRemoteAddr("198.51.100.1");
            MockHttpServletResponse res = new MockHttpServletResponse();
            filter.doFilter(req, res, chain);
            if (res.getStatus() == 200) allowed++;
            if (res.getStatus() == 429) {
                blocked++;
                assertThat(res.getHeader("Retry-After")).isNotBlank();
                assertThat(res.getHeader(HttpHeaders.CACHE_CONTROL)).isEqualTo("no-store");
            }
        }
        assertThat(allowed).isEqualTo(2);
        assertThat(blocked).isEqualTo(2);

        // GET /api/public/captcha rate-limited
        for (int i = 0; i < 3; i++) {
            MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/public/captcha");
            req.setRemoteAddr("198.51.100.2");
            MockHttpServletResponse res = new MockHttpServletResponse();
            filter.doFilter(req, res, chain);
            assertThat(res.getStatus()).isEqualTo(i < 2 ? 200 : 429);
        }

        // PUT /api/owners/change-password rate-limited
        for (int i = 0; i < 3; i++) {
            MockHttpServletRequest req = new MockHttpServletRequest("PUT", "/api/owners/change-password");
            req.setRemoteAddr("198.51.100.3");
            MockHttpServletResponse res = new MockHttpServletResponse();
            filter.doFilter(req, res, chain);
            assertThat(res.getStatus()).isEqualTo(i < 2 ? 200 : 429);
        }
    }

    // ------------------------------------------------------------------
    // 3. CSRF Token Service & Filter
    // ------------------------------------------------------------------

    @Test
    void csrfTokenServiceRejectsWeakShortOrReusedSecrets() {
        CsrfTokenService svc = new CsrfTokenService();
        assertThatThrownBy(() -> svc.validateAndInitKey("", JWT_SECRET, OTP_SECRET))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> svc.validateAndInitKey("short-secret", JWT_SECRET, OTP_SECRET))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> svc.validateAndInitKey(JWT_SECRET, JWT_SECRET, OTP_SECRET))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> svc.validateAndInitKey(OTP_SECRET, JWT_SECRET, OTP_SECRET))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void csrfFilterBlocksCrossOriginNullMissingSpoofedBearerAndSessionReplay() throws Exception {
        CsrfTokenService csrfService = newCsrfService();
        CsrfProtectionFilter filter = new CsrfProtectionFilter(csrfService, "https://studentpg.in,http://localhost:3000");
        FilterChain chain = mock(FilterChain.class);

        String anonToken = csrfService.issueTokenForSession(null);

        // Cross-origin POST rejected even with valid token & Bearer header (no Bearer exemption)
        MockHttpServletRequest crossOrigin = new MockHttpServletRequest("POST", "/api/auth/login");
        crossOrigin.addHeader("Origin", "https://evil.example.com");
        crossOrigin.addHeader("Authorization", "Bearer arbitrary.jwt.token");
        crossOrigin.addHeader(CsrfTokenService.CSRF_HEADER_NAME, anonToken);
        crossOrigin.setCookies(new Cookie(CsrfTokenService.CSRF_COOKIE_NAME, anonToken));
        MockHttpServletResponse res1 = new MockHttpServletResponse();
        filter.doFilter(crossOrigin, res1, chain);
        assertThat(res1.getStatus()).isEqualTo(403);
        assertThat(res1.getHeader(HttpHeaders.CACHE_CONTROL)).isEqualTo("no-store");

        // Subdomain/suffix spoof rejected
        MockHttpServletRequest spoofOrigin = new MockHttpServletRequest("POST", "/api/auth/login");
        spoofOrigin.addHeader("Origin", "https://studentpg.in.evil.com");
        spoofOrigin.addHeader(CsrfTokenService.CSRF_HEADER_NAME, anonToken);
        spoofOrigin.setCookies(new Cookie(CsrfTokenService.CSRF_COOKIE_NAME, anonToken));
        MockHttpServletResponse res2 = new MockHttpServletResponse();
        filter.doFilter(spoofOrigin, res2, chain);
        assertThat(res2.getStatus()).isEqualTo(403);

        // Null origin rejected
        MockHttpServletRequest nullOrigin = new MockHttpServletRequest("POST", "/api/auth/login");
        nullOrigin.addHeader("Origin", "null");
        nullOrigin.addHeader(CsrfTokenService.CSRF_HEADER_NAME, anonToken);
        nullOrigin.setCookies(new Cookie(CsrfTokenService.CSRF_COOKIE_NAME, anonToken));
        MockHttpServletResponse res3 = new MockHttpServletResponse();
        filter.doFilter(nullOrigin, res3, chain);
        assertThat(res3.getStatus()).isEqualTo(403);

        // Missing both Origin and Referer rejected
        MockHttpServletRequest noOrigin = new MockHttpServletRequest("DELETE", "/api/pgs/1");
        noOrigin.addHeader(CsrfTokenService.CSRF_HEADER_NAME, anonToken);
        noOrigin.setCookies(new Cookie(CsrfTokenService.CSRF_COOKIE_NAME, anonToken));
        MockHttpServletResponse res4 = new MockHttpServletResponse();
        filter.doFilter(noOrigin, res4, chain);
        assertThat(res4.getStatus()).isEqualTo(403);

        // Sec-Fetch-Site: cross-site rejected even if Origin matches
        MockHttpServletRequest badFetchSite = new MockHttpServletRequest("PUT", "/api/owners/change-password");
        badFetchSite.addHeader("Origin", "https://studentpg.in");
        badFetchSite.addHeader("Sec-Fetch-Site", "cross-site");
        badFetchSite.addHeader(CsrfTokenService.CSRF_HEADER_NAME, anonToken);
        badFetchSite.setCookies(new Cookie(CsrfTokenService.CSRF_COOKIE_NAME, anonToken));
        MockHttpServletResponse res5 = new MockHttpServletResponse();
        filter.doFilter(badFetchSite, res5, chain);
        assertThat(res5.getStatus()).isEqualTo(403);

        // Unsigned naive double-submit rejected
        MockHttpServletRequest unsigned = new MockHttpServletRequest("POST", "/api/contact");
        unsigned.addHeader("Origin", "https://studentpg.in");
        unsigned.addHeader("Sec-Fetch-Site", "same-origin");
        unsigned.addHeader(CsrfTokenService.CSRF_HEADER_NAME, "naive-unsigned-value");
        unsigned.setCookies(new Cookie(CsrfTokenService.CSRF_COOKIE_NAME, "naive-unsigned-value"));
        MockHttpServletResponse res6 = new MockHttpServletResponse();
        filter.doFilter(unsigned, res6, chain);
        assertThat(res6.getStatus()).isEqualTo(403);

        // Token bound to session A cannot be replayed on session B
        String sessionAToken = csrfService.issueTokenForSession("jwt-session-A");
        MockHttpServletRequest replay = new MockHttpServletRequest("PATCH", "/api/admin/pgs/1/approve");
        replay.addHeader("Origin", "https://studentpg.in");
        replay.addHeader("Sec-Fetch-Site", "same-origin");
        replay.addHeader(CsrfTokenService.CSRF_HEADER_NAME, sessionAToken);
        replay.setCookies(
                new Cookie(AuthCookieHelper.ACCESS_TOKEN_COOKIE, "jwt-session-B"),
                new Cookie(CsrfTokenService.CSRF_COOKIE_NAME, sessionAToken)
        );
        MockHttpServletResponse res7 = new MockHttpServletResponse();
        filter.doFilter(replay, res7, chain);
        assertThat(res7.getStatus()).isEqualTo(403);

        // Valid same-origin Referer fallback (when Origin omitted) with matching session-bound token succeeds
        String validSessionToken = csrfService.issueTokenForSession("jwt-session-A");
        MockHttpServletRequest validReferer = new MockHttpServletRequest("PUT", "/api/owners/profile");
        validReferer.addHeader("Referer", "https://studentpg.in/owner/settings?tab=profile");
        validReferer.addHeader("Sec-Fetch-Site", "same-origin");
        validReferer.addHeader(CsrfTokenService.CSRF_HEADER_NAME, validSessionToken);
        validReferer.setCookies(
                new Cookie(AuthCookieHelper.ACCESS_TOKEN_COOKIE, "jwt-session-A"),
                new Cookie(CsrfTokenService.CSRF_COOKIE_NAME, validSessionToken)
        );
        MockHttpServletResponse res8 = new MockHttpServletResponse();
        filter.doFilter(validReferer, res8, chain);
        assertThat(res8.getStatus()).isEqualTo(200);

        // GET and OPTIONS pass without CSRF header
        MockHttpServletRequest getReq = new MockHttpServletRequest("GET", "/api/auth/csrf");
        MockHttpServletResponse getRes = new MockHttpServletResponse();
        filter.doFilter(getReq, getRes, chain);
        assertThat(getRes.getStatus()).isEqualTo(200);

        MockHttpServletRequest optReq = new MockHttpServletRequest("OPTIONS", "/api/auth/login");
        MockHttpServletResponse optRes = new MockHttpServletResponse();
        filter.doFilter(optReq, optRes, chain);
        assertThat(optRes.getStatus()).isEqualTo(200);

        verify(chain, times(3)).doFilter(any(), any());
    }

    // ------------------------------------------------------------------
    // 4. Host-Only Cookies & Cache-Control: no-store
    // ------------------------------------------------------------------

    @Test
    void authAndOwnerControllersSetHostOnlyCookiesRotateCsrfClearOnRevocationAndNoStore() {
        AuthCookieHelper prodCookieHelper = new AuthCookieHelper(true, "Lax", "", 3600000L);
        CsrfTokenService csrfService = newCsrfService();

        ResponseCookie access = prodCookieHelper.buildAccessTokenCookie("jwt-123");
        assertThat(access.toString())
                .contains("HttpOnly")
                .contains("Secure")
                .contains("SameSite=Lax")
                .contains("Path=/")
                .doesNotContain("Domain=");

        ResponseCookie csrf = prodCookieHelper.buildCsrfCookie("tok");
        assertThat(csrf.toString())
                .doesNotContain("HttpOnly")
                .contains("Secure")
                .contains("SameSite=Lax")
                .contains("Path=/")
                .doesNotContain("Domain=");

        AuthService authService = mock(AuthService.class);
        when(authService.login(any(LoginRequest.class)))
                .thenReturn(new AuthLoginResult("new-jwt", "owner@example.com", "OWNER"));
        AuthController authController = new AuthController(authService, prodCookieHelper, csrfService);

        ResponseEntity<Map<String, String>> csrfResp = authController.issueCsrfToken(new MockHttpServletRequest("GET", "/api/auth/csrf"));
        assertThat(csrfResp.getHeaders().getFirst(HttpHeaders.CACHE_CONTROL)).isEqualTo("no-store");
        assertThat(csrfResp.getHeaders().get(HttpHeaders.SET_COOKIE)).anyMatch(s -> s.startsWith("csrf_token=") && !s.contains("Domain="));

        LoginRequest loginReq = new LoginRequest();
        loginReq.setEmail("owner@example.com");
        loginReq.setPassword("Pass!123");
        var loginResp = authController.login(loginReq);
        List<String> loginCookies = loginResp.getHeaders().get(HttpHeaders.SET_COOKIE);
        assertThat(loginCookies).hasSize(2);
        String issuedCsrf = loginCookies.stream()
                .filter(c -> c.startsWith("csrf_token="))
                .map(c -> c.substring("csrf_token=".length(), c.indexOf(';')))
                .findFirst().orElseThrow();
        assertThat(csrfService.verifyTokenForSession(issuedCsrf, "new-jwt")).isTrue();
        assertThat(csrfService.verifyTokenForSession(issuedCsrf, null)).isFalse();
        assertThat(loginResp.getHeaders().getFirst(HttpHeaders.CACHE_CONTROL)).isEqualTo("no-store");

        var logoutResp = authController.logout();
        assertThat(logoutResp.getHeaders().get(HttpHeaders.SET_COOKIE))
                .hasSize(2)
                .allMatch(c -> c.contains("Max-Age=0") && !c.contains("Domain="));

        OwnerService ownerService = mock(OwnerService.class);
        JwtService jwtService = mock(JwtService.class);
        OwnerController ownerController = new OwnerController(ownerService, jwtService, prodCookieHelper, csrfService);

        when(ownerService.getMyProfile()).thenReturn(mock(OwnerProfileResponse.class));
        assertThat(ownerController.getMyProfile().getHeaders().getFirst(HttpHeaders.CACHE_CONTROL)).isEqualTo("no-store");

        ChangePasswordRequest cpReq = new ChangePasswordRequest();
        when(ownerService.changePassword(cpReq)).thenReturn("Password changed.");
        var cpResp = ownerController.changePassword(cpReq);
        assertThat(cpResp.getHeaders().get(HttpHeaders.SET_COOKIE))
                .hasSize(2)
                .allMatch(c -> c.contains("Max-Age=0"));
        assertThat(cpResp.getHeaders().getFirst(HttpHeaders.CACHE_CONTROL)).isEqualTo("no-store");

        VerifyEmailChangeRequest ecReq = new VerifyEmailChangeRequest("123456");
        when(ownerService.verifyEmailChange(ecReq)).thenReturn(OwnerService.EMAIL_CHANGE_VERIFIED_MESSAGE);
        var ecResp = ownerController.verifyEmailChange(ecReq);
        assertThat(ecResp.getHeaders().get(HttpHeaders.SET_COOKIE))
                .hasSize(2)
                .allMatch(c -> c.contains("Max-Age=0"));

        AdminService adminService = mock(AdminService.class);
        when(adminService.getVerificationDocument(eq("o1"), eq("ref-1")))
                .thenReturn(new AdminService.VerificationDocument(new byte[]{1, 2, 3}, "application/pdf", "id.pdf", "ref-1"));
        OwnerVerificationAdminController adminCtrl = new OwnerVerificationAdminController(adminService);
        var docResp = adminCtrl.getDocument("o1", "ref-1");
        assertThat(docResp.getHeaders().getFirst(HttpHeaders.CACHE_CONTROL)).isEqualTo("no-store");
        assertThat(docResp.getHeaders().getFirst("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(docResp.getHeaders().getFirst("X-Document-Ref")).isEqualTo("ref-1");
    }

    // ------------------------------------------------------------------
    // 5. 4 MB Upload Cap on Report Issue & Spoof-Resistant ContactController IP
    // ------------------------------------------------------------------

    @Test
    void reportIssueRejectsAggregateSizeExceedingLimitWithoutUploadingToCloudinary() {
        MongoTemplate mongoTemplate = mock(MongoTemplate.class);
        CloudinaryService cloudinaryService = mock(CloudinaryService.class);
        ClientIpResolver resolver = new ClientIpResolver("127.0.0.1/32", PROXY_SECRET);
        ContactController controller = new ContactController(mongoTemplate, cloudinaryService, null, resolver);
        ReflectionTestUtils.setField(controller, "captchaSecret", "batch4-captcha-secret");

        var captchaBody = (Map<?, ?>) controller.getCaptcha().getBody();
        String token = String.valueOf(captchaBody.get("token"));
        String question = String.valueOf(captchaBody.get("question"));
        String[] parts = question.split("\\+");
        int answer = Integer.parseInt(parts[0].trim()) + Integer.parseInt(parts[1].replace("= ?", "").trim());

        when(mongoTemplate.findAndModify(any(), any(), any(), eq(org.bson.Document.class), eq("captcha_tokens")))
                .thenReturn(new org.bson.Document("answer", answer));
        when(mongoTemplate.findAndModify(any(), any(), any(), eq(org.bson.Document.class), eq("request_rate_limits")))
                .thenReturn(new org.bson.Document("count", 1));

        ContactController.ReportIssueRequest req = new ContactController.ReportIssueRequest();
        req.setTitle("Oversized evidence");
        req.setDetail("Testing aggregate 3.7 MB cap across two files.");
        req.setCaptchaToken(token);
        req.setCaptchaAnswer(String.valueOf(answer));
        req.setImages(new MultipartFile[]{
                new MockMultipartFile("images", "a.png", "image/png", new byte[2_100_000]),
                new MockMultipartFile("images", "b.png", "image/png", new byte[2_100_000])
        });

        MockHttpServletRequest servletReq = new MockHttpServletRequest("POST", "/api/report-issue");
        servletReq.setRemoteAddr("198.51.100.55");
        servletReq.addHeader("X-Forwarded-For", "203.0.113.10");

        var resp = controller.reportIssue(req, servletReq);
        assertThat(resp.getStatusCode().value()).isEqualTo(413);
        assertThat(ImageValidator.MAX_IMAGE_SIZE).isEqualTo(3_900_000L);
        verifyNoInteractions(cloudinaryService);
    }
}
