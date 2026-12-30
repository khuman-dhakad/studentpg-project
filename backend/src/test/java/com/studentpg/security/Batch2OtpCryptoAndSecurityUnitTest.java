package com.studentpg.security;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.studentpg.common.exception.GlobalExceptionHandler;
import com.studentpg.common.exception.RateLimitExceededException;
import com.studentpg.infrastructure.cloudinary.CloudinaryService;
import com.studentpg.infrastructure.email.EmailService;
import com.studentpg.modules.admin.entity.Admin;
import com.studentpg.modules.admin.repository.AdminRepository;
import com.studentpg.modules.auth.dto.request.LoginRequest;
import com.studentpg.modules.auth.service.AuthService;
import com.studentpg.modules.owner.controller.OwnerController;
import com.studentpg.modules.owner.entity.PendingRegistration;
import com.studentpg.security.config.AdminSeeder;
import com.studentpg.security.filter.JwtAuthenticationFilter;
import com.studentpg.security.userdetails.CustomUserDetailsService;
import com.studentpg.security.userdetails.StudentPgUserDetails;
import com.mongodb.MongoCommandException;
import com.mongodb.ServerAddress;
import com.mongodb.client.result.UpdateResult;
import jakarta.servlet.FilterChain;
import org.bson.BsonArray;
import org.bson.BsonDocument;
import org.bson.BsonInt32;
import org.bson.BsonString;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import com.studentpg.modules.owner.dto.request.OwnerRegisterRequest;
import com.studentpg.modules.owner.dto.request.ResetPasswordRequest;
import com.studentpg.modules.owner.dto.request.UpdateOwnerProfileRequest;
import com.studentpg.modules.owner.dto.request.VerifyEmailChangeRequest;
import com.studentpg.modules.owner.dto.response.MessageResponse;
import com.studentpg.modules.owner.entity.Owner;
import com.studentpg.modules.owner.repository.OwnerRepository;
import com.studentpg.modules.owner.service.OtpCryptoService;
import com.studentpg.modules.owner.service.OtpPurpose;
import com.studentpg.modules.owner.service.OtpRateLimitService;
import com.studentpg.modules.owner.service.OwnerService;
import com.studentpg.security.jwt.JwtService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.RestTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class Batch2OtpCryptoAndSecurityUnitTest {

    private static final String TEST_OTP_SECRET = "batch2-otp-hmac-secret-at-least-32-bytes-random-2026";
    private static final String TEST_JWT_SECRET = "batch2-jwt-secret-distinct-from-otp-secret-at-least-64-bytes-long-2026";

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void missingWeakOrReusedHmacSecretFailsStartupSafely() {
        assertThatThrownBy(() -> new OtpCryptoService("", TEST_JWT_SECRET))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("must be configured");
        assertThatThrownBy(() -> new OtpCryptoService("   ", TEST_JWT_SECRET))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new OtpCryptoService("short-secret-under-32-bytes", TEST_JWT_SECRET))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("at least 32 bytes");
        assertThatThrownBy(() -> new OtpCryptoService("change-me-to-a-very-long-placeholder-secret-2026", TEST_JWT_SECRET))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("strong randomly generated");
        assertThatThrownBy(() -> new OtpCryptoService("a".repeat(48), TEST_JWT_SECRET))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("strong randomly generated");
        assertThatThrownBy(() -> new OtpCryptoService(TEST_JWT_SECRET, TEST_JWT_SECRET))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("distinct from JWT_SECRET");
    }

    @Test
    void subkeysAndChallengeBindingAreStrictlyIsolated() {
        OtpCryptoService crypto = new OtpCryptoService(TEST_OTP_SECRET, TEST_JWT_SECRET);
        String otp = crypto.generateOtp();
        assertThat(otp).matches("^\\d{6}$");

        String regHash = crypto.createEncodedChallengeHash(OtpPurpose.REGISTRATION, "owner-1", "alice@example.com", otp);
        assertThat(regHash).matches("^v2:[0-9a-f]{32}:[0-9a-f]{64}$");
        assertThat(crypto.verifyStoredOtp(OtpPurpose.REGISTRATION, "owner-1", "alice@example.com", regHash, otp)).isTrue();

        // Purpose, owner, email, OTP, and malformed challenge tampering must all fail
        assertThat(crypto.verifyStoredOtp(OtpPurpose.PASSWORD_RESET, "owner-1", "alice@example.com", regHash, otp)).isFalse();
        assertThat(crypto.verifyStoredOtp(OtpPurpose.EMAIL_CHANGE, "owner-1", "alice@example.com", regHash, otp)).isFalse();
        assertThat(crypto.verifyStoredOtp(OtpPurpose.REGISTRATION, "owner-2", "alice@example.com", regHash, otp)).isFalse();
        assertThat(crypto.verifyStoredOtp(OtpPurpose.REGISTRATION, "owner-1", "bob@example.com", regHash, otp)).isFalse();
        assertThat(crypto.verifyStoredOtp(OtpPurpose.REGISTRATION, "owner-1", "alice@example.com", regHash, "000000".equals(otp) ? "111111" : "000000")).isFalse();
        assertThat(crypto.verifyStoredOtp(OtpPurpose.REGISTRATION, "owner-1", "alice@example.com", "v2:bad:format", otp)).isFalse();
        assertThat(crypto.verifyStoredOtp(OtpPurpose.REGISTRATION, "owner-1", "alice@example.com", regHash, "12345")).isFalse();

        // Rate-limit identifiers never contain plaintext emails and isolate purposes
        String regId = crypto.computeRateLimitId(OtpPurpose.REGISTRATION, "Alice@Example.com");
        String resetId = crypto.computeRateLimitId(OtpPurpose.PASSWORD_RESET, "Alice@Example.com");
        assertThat(regId).isNotEqualTo(resetId);
        assertThat(regId.toLowerCase()).doesNotContain("alice").doesNotContain("example.com");
        assertThat(regId).isEqualTo(crypto.computeRateLimitId(OtpPurpose.REGISTRATION, "alice@example.com"));

        // Different OTP_HMAC_SECRET produces different rate-limit IDs and invalidates challenges
        OtpCryptoService rotated = new OtpCryptoService("rotated-otp-hmac-secret-at-least-32-bytes-random-2027", TEST_JWT_SECRET);
        assertThat(rotated.computeRateLimitId(OtpPurpose.REGISTRATION, "alice@example.com")).isNotEqualTo(regId);
        assertThat(rotated.verifyStoredOtp(OtpPurpose.REGISTRATION, "owner-1", "alice@example.com", regHash, otp)).isFalse();
    }

    @Test
    void legacyUnsaltedHashIsAcceptedOnlyForRegistrationAndResetNotEmailChange() throws Exception {
        OtpCryptoService crypto = new OtpCryptoService(TEST_OTP_SECRET, TEST_JWT_SECRET);
        String otp = "654321";
        String legacyHash = HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(otp.getBytes(StandardCharsets.UTF_8)));

        assertThat(crypto.verifyStoredOtp(OtpPurpose.REGISTRATION, "owner-1", "a@example.com", legacyHash, otp)).isTrue();
        assertThat(crypto.verifyStoredOtp(OtpPurpose.PASSWORD_RESET, "owner-1", "a@example.com", legacyHash, otp)).isTrue();
        assertThat(crypto.verifyStoredOtp(OtpPurpose.EMAIL_CHANGE, "owner-1", "a@example.com", legacyHash, otp)).isFalse();
    }

    @Test
    void databaseFailuresFailClosedAndSendZeroEmails() {
        OtpCryptoService crypto = new OtpCryptoService(TEST_OTP_SECRET, TEST_JWT_SECRET);
        MongoTemplate brokenMongo = mock(MongoTemplate.class);
        when(brokenMongo.findAndModify(any(Query.class), any(Update.class), any(), any(), anyString()))
                .thenThrow(new DataAccessResourceFailureException("mongo down"));

        OtpRateLimitService rateLimiter = new OtpRateLimitService(brokenMongo, crypto);
        OtpRateLimitService.ReservationResult res =
                rateLimiter.reserveOtpIssuance(OtpPurpose.REGISTRATION, "a@example.com", System.currentTimeMillis());
        assertThat(res.status()).isEqualTo(OtpRateLimitService.Status.UNAVAILABLE);

        OwnerRepository ownerRepo = mock(OwnerRepository.class);
        AdminRepository adminRepo = mock(AdminRepository.class);
        EmailService emailService = mock(EmailService.class);
        OwnerService service = new OwnerService(
                ownerRepo, adminRepo, mock(JwtService.class), mock(CloudinaryService.class),
                emailService, mock(PasswordEncoder.class), brokenMongo, crypto, rateLimiter);

        OwnerRegisterRequest req = new OwnerRegisterRequest("Alice", "a@example.com", "StrongPass!1", "9876543210", "");
        when(adminRepo.existsByEmailIgnoreCase("a@example.com")).thenReturn(false);
        when(ownerRepo.findByEmailIgnoreCase("a@example.com")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.registerOwner(req))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Unable to process verification request");
        verifyNoInteractions(emailService);

        // Missing MongoTemplate also fails closed
        OtpRateLimitService noMongoLimiter = new OtpRateLimitService(null, crypto);
        assertThat(noMongoLimiter.reserveOtpIssuance(OtpPurpose.REGISTRATION, "a@example.com", System.currentTimeMillis()).status())
                .isEqualTo(OtpRateLimitService.Status.UNAVAILABLE);
    }

    @Test
    void resetPasswordAndVerifyEmailChangeControllersReturnTruthfulHttpStatusesAndExpireCookie() {
        OwnerService ownerService = mock(OwnerService.class);
        JwtService jwtService = mock(JwtService.class);
        com.studentpg.security.util.AuthCookieHelper cookieHelper =
                new com.studentpg.security.util.AuthCookieHelper(false, "Lax", "", 3600000L);
        com.studentpg.security.csrf.CsrfTokenService csrfService =
                new com.studentpg.security.csrf.CsrfTokenService();
        csrfService.validateAndInitKey(
                "test-csrf-hmac-secret-for-batch2-unit-at-least-32-bytes-long-2026",
                "test-jwt-secret-distinct",
                "test-otp-secret-distinct"
        );
        OwnerController controller = new OwnerController(ownerService, jwtService, cookieHelper, csrfService);

        ResetPasswordRequest resetReq = new ResetPasswordRequest();
        resetReq.setEmail("a@example.com");
        resetReq.setOtp("123456");
        resetReq.setNewPassword("NewStrongPass!1");

        when(ownerService.resetPassword(resetReq)).thenReturn(OwnerService.GENERIC_RESET_FAIL_MESSAGE);
        ResponseEntity<MessageResponse> failReset = controller.resetPassword(resetReq);
        assertThat(failReset.getStatusCode().value()).isEqualTo(400);
        assertThat(failReset.getBody().isSuccess()).isFalse();

        when(ownerService.resetPassword(resetReq)).thenReturn("Password reset successfully.");
        ResponseEntity<MessageResponse> okReset = controller.resetPassword(resetReq);
        assertThat(okReset.getStatusCode().value()).isEqualTo(200);
        assertThat(okReset.getBody().isSuccess()).isTrue();

        VerifyEmailChangeRequest ecReq = new VerifyEmailChangeRequest("654321");
        when(ownerService.verifyEmailChange(ecReq)).thenReturn(OwnerService.GENERIC_EMAIL_CHANGE_FAIL_MESSAGE);
        ResponseEntity<MessageResponse> failEc = controller.verifyEmailChange(ecReq);
        assertThat(failEc.getStatusCode().value()).isEqualTo(400);
        assertThat(failEc.getHeaders().getFirst(HttpHeaders.SET_COOKIE)).isNull();

        when(ownerService.verifyEmailChange(ecReq)).thenReturn(OwnerService.EMAIL_CHANGE_VERIFIED_MESSAGE);
        ResponseEntity<MessageResponse> okEc = controller.verifyEmailChange(ecReq);
        assertThat(okEc.getStatusCode().value()).isEqualTo(200);
        assertThat(okEc.getHeaders().getFirst(HttpHeaders.SET_COOKIE)).contains("Max-Age=0");

        GlobalExceptionHandler handler = new GlobalExceptionHandler();
        ResponseEntity<?> rlResp = handler.handleRateLimitExceeded(new RateLimitExceededException("Too many attempts.", 45));
        assertThat(rlResp.getStatusCode().value()).isEqualTo(429);
        assertThat(rlResp.getHeaders().getFirst("Retry-After")).isEqualTo("45");
    }

    @Test
    void logsAndResponsesNeverExposePasswordsOtpsOrSecrets() {
        Logger logger = (Logger) LoggerFactory.getLogger(OwnerService.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            OtpCryptoService crypto = new OtpCryptoService(TEST_OTP_SECRET, TEST_JWT_SECRET);
            OtpRateLimitService limiter = mock(OtpRateLimitService.class);
            when(limiter.reserveOtpIssuance(any(), anyString(), any(Long.class)))
                    .thenReturn(new OtpRateLimitService.ReservationResult(OtpRateLimitService.Status.ALLOWED, 0L));
            EmailService emailService = mock(EmailService.class);
            doThrow(new RuntimeException("SMTP rejected secret=xyz999"))
                    .when(emailService).sendRegistrationOtpEmail(anyString(), anyString(), any());

            OwnerRepository ownerRepo = mock(OwnerRepository.class);
            AdminRepository adminRepo = mock(AdminRepository.class);
            MongoTemplate mockMongo = mock(MongoTemplate.class);
            when(adminRepo.existsByEmailIgnoreCase("victim@example.com")).thenReturn(false);
            when(ownerRepo.findByEmailIgnoreCase("victim@example.com")).thenReturn(Optional.empty());

            OwnerService service = new OwnerService(
                    ownerRepo, adminRepo, mock(JwtService.class), mock(CloudinaryService.class),
                    emailService, mock(PasswordEncoder.class), mockMongo, crypto, limiter);

            String secretPassword = "SuperSecretPassword!99";
            OwnerRegisterRequest req = new OwnerRegisterRequest("Alice", "victim@example.com", secretPassword, "9876543210", "");
            String regResponse = service.registerOwner(req);
            assertThat(regResponse)
                    .isEqualTo(OwnerService.GENERIC_REGISTER_MESSAGE)
                    .doesNotContain("xyz999")
                    .doesNotContain(secretPassword);

            String allLogs = appender.list.stream().map(ILoggingEvent::getFormattedMessage).reduce("", String::concat);
            assertThat(allLogs).doesNotContain(secretPassword);
            assertThat(allLogs).doesNotContain("victim@example.com");
            assertThat(allLogs).doesNotContain("xyz999");
            assertThat(allLogs).doesNotContain(TEST_OTP_SECRET);

            // Profile update request never echoes currentPassword and uses atomic findAndModify
            Owner owner = new Owner();
            owner.setId("owner-1");
            owner.setEmail("a@example.com");
            owner.setPassword("hashed");
            when(ownerRepo.findByEmailIgnoreCase("a@example.com")).thenReturn(Optional.of(owner));
            when(mockMongo.findAndModify(any(Query.class), any(Update.class), any(), org.mockito.ArgumentMatchers.eq(Owner.class)))
                    .thenReturn(owner);
            SecurityContextHolder.getContext().setAuthentication(
                    new TestingAuthenticationToken("a@example.com", "pw", "ROLE_OWNER"));
            UpdateOwnerProfileRequest upd = new UpdateOwnerProfileRequest();
            upd.setName("Alice");
            upd.setEmail("a@example.com");
            upd.setPhone("9876543210");
            upd.setWhatsappNumber("9876543210");
            upd.setCurrentPassword(secretPassword);
            String msg = service.updateMyProfile(upd);
            assertThat(msg).doesNotContain(secretPassword);
        } finally {
            logger.detachAppender(appender);
        }
    }

    @Test
    void emailServiceLogsSanitizeRecipientSenderResponseBodyAndErrorMessage() {
        Logger emailLogger = (Logger) LoggerFactory.getLogger(EmailService.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        emailLogger.addAppender(appender);
        try {
            JavaMailSender mailSender = mock(JavaMailSender.class);
            doThrow(new MailSendException("SMTP error for sensitive-user@example.com secret=smtp-leak-99"))
                    .when(mailSender).send(any(org.springframework.mail.SimpleMailMessage.class));

            RestTemplate restTemplate = mock(RestTemplate.class);
            when(restTemplate.postForEntity(anyString(), any(), org.mockito.ArgumentMatchers.eq(String.class)))
                    .thenThrow(HttpServerErrorException.create(
                            HttpStatus.BAD_GATEWAY,
                            "Bad Gateway",
                            HttpHeaders.EMPTY,
                            "{\"error\":\"brevo-provider-secret-42 sensitive-user@example.com\"}".getBytes(StandardCharsets.UTF_8),
                            StandardCharsets.UTF_8
                    ));

            EmailService emailService = new EmailService(mailSender, restTemplate);
            ReflectionTestUtils.setField(emailService, "brevoUrl", "https://api.brevo.example/v3/smtp/email");
            ReflectionTestUtils.setField(emailService, "brevoApiKey", "fake-test-key");
            ReflectionTestUtils.setField(emailService, "fromEmail", "noreply@studentpg.example");
            ReflectionTestUtils.setField(emailService, "brevoSenderEmail", "sender@studentpg.example");

            assertThatThrownBy(() -> emailService.sendRegistrationOtpEmail("sensitive-user@example.com", "456789"))
                    .isInstanceOf(MailSendException.class)
                    .hasMessage("Email delivery provider failed")
                    .hasMessageNotContaining("sensitive-user@example.com")
                    .hasMessageNotContaining("brevo-provider-secret-42")
                    .hasMessageNotContaining("456789");

            String allLogs = appender.list.stream()
                    .map(ILoggingEvent::getFormattedMessage)
                    .reduce("", (a, b) -> a + "\n" + b);
            assertThat(allLogs)
                    .contains("SMTP")
                    .contains("Brevo API")
                    .contains("502")
                    .contains("MailSendException")
                    .doesNotContain("sensitive-user@example.com")
                    .doesNotContain("sender@studentpg.example")
                    .doesNotContain("noreply@studentpg.example")
                    .doesNotContain("smtp-leak-99")
                    .doesNotContain("brevo-provider-secret-42")
                    .doesNotContain("456789");
        } finally {
            emailLogger.detachAppender(appender);
        }
    }

    @Test
    void authServiceLoginLogsUseEntityIdNotPlaintextEmail() {
        Logger authLogger = (Logger) LoggerFactory.getLogger(AuthService.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        authLogger.addAppender(appender);
        try {
            AdminRepository adminRepo = mock(AdminRepository.class);
            OwnerRepository ownerRepo = mock(OwnerRepository.class);
            PasswordEncoder encoder = mock(PasswordEncoder.class);
            JwtService jwt = mock(JwtService.class);
            MongoTemplate mongo = mock(MongoTemplate.class);

            Owner owner = new Owner();
            owner.setId("owner-log-42");
            owner.setEmail("private-owner@example.com");
            owner.setPassword("hashed");
            owner.setActive(true);
            owner.setEmailVerified(true);
            owner.setTokenVersion(2L);
            when(adminRepo.findByEmailIgnoreCase("private-owner@example.com")).thenReturn(Optional.empty());
            when(ownerRepo.findByEmailIgnoreCase("private-owner@example.com")).thenReturn(Optional.of(owner));
            when(encoder.matches("Pass!1234", "hashed")).thenReturn(true);
            when(jwt.generateToken("private-owner@example.com", 2L)).thenReturn("jwt-ok");
            when(mongo.updateFirst(any(Query.class), any(Update.class), org.mockito.ArgumentMatchers.eq(Owner.class)))
                    .thenReturn(UpdateResult.acknowledged(1L, 1L, null));

            AuthService authService = new AuthService(adminRepo, ownerRepo, encoder, jwt, mongo);
            LoginRequest loginReq = new LoginRequest();
            loginReq.setEmail("private-owner@example.com");
            loginReq.setPassword("Pass!1234");
            authService.login(loginReq);

            String logs = appender.list.stream().map(ILoggingEvent::getFormattedMessage).reduce("", String::concat);
            assertThat(logs).contains("owner-log-42").doesNotContain("private-owner@example.com");
        } finally {
            authLogger.detachAppender(appender);
        }
    }

    @Test
    void adminSeederAndJwtFilterLogsSanitizeEmailsAndRawTokens() throws Exception {
        Logger seederLogger = (Logger) LoggerFactory.getLogger(AdminSeeder.class);
        Logger filterLogger = (Logger) LoggerFactory.getLogger(JwtAuthenticationFilter.class);
        ListAppender<ILoggingEvent> seederAppender = new ListAppender<>();
        ListAppender<ILoggingEvent> filterAppender = new ListAppender<>();
        seederAppender.start();
        filterAppender.start();
        seederLogger.addAppender(seederAppender);
        filterLogger.addAppender(filterAppender);
        try {
            AdminRepository adminRepo = mock(AdminRepository.class);
            PasswordEncoder encoder = mock(PasswordEncoder.class);
            when(encoder.encode("SeedAdmin!1")).thenReturn("encoded-seed");
            Admin saved = new Admin("Super Admin", "seed-admin@example.com", "encoded-seed", "ADMIN");
            saved.setId("admin-seed-7");
            when(adminRepo.existsByEmailIgnoreCase("seed-admin@example.com")).thenReturn(false, true);
            when(adminRepo.save(any(Admin.class))).thenReturn(saved);

            AdminSeeder seeder = new AdminSeeder(adminRepo, encoder);
            ReflectionTestUtils.setField(seeder, "seedEmail", "seed-admin@example.com");
            ReflectionTestUtils.setField(seeder, "seedPassword", "SeedAdmin!1");
            seeder.run();
            seeder.run();

            String seederLogs = seederAppender.list.stream()
                    .map(ILoggingEvent::getFormattedMessage).reduce("", (a, b) -> a + "\n" + b);
            assertThat(seederLogs)
                    .contains("admin-seed-7")
                    .contains("already exists")
                    .doesNotContain("seed-admin@example.com")
                    .doesNotContain("SeedAdmin!1");

            JwtService jwt = mock(JwtService.class);
            CustomUserDetailsService uds = mock(CustomUserDetailsService.class);
            String fakeToken = "eyJhbGciOiJIUzUxMiJ9.fake-raw-jwt-payload.fake-sig";
            StudentPgUserDetails details = new StudentPgUserDetails(
                    "owner-jwt-9", "jwt-owner@example.com", "hashed", "OWNER", 3L, true);
            when(jwt.extractEmail(fakeToken)).thenReturn("jwt-owner@example.com");
            when(uds.loadUserByUsername("jwt-owner@example.com")).thenReturn(details);
            when(jwt.isTokenValid(fakeToken, "jwt-owner@example.com", 3L)).thenReturn(false);

            JwtAuthenticationFilter filter = new JwtAuthenticationFilter(jwt, uds);
            MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/owners/profile");
            req.addHeader("Authorization", "Bearer " + fakeToken);
            filter.doFilter(req, new MockHttpServletResponse(), mock(FilterChain.class));

            when(jwt.extractEmail("broken-token")).thenThrow(new IllegalArgumentException("bad token for jwt-owner@example.com"));
            MockHttpServletRequest req2 = new MockHttpServletRequest("GET", "/api/owners/profile");
            req2.addHeader("Authorization", "Bearer broken-token");
            filter.doFilter(req2, new MockHttpServletResponse(), mock(FilterChain.class));

            String filterLogs = filterAppender.list.stream()
                    .map(ILoggingEvent::getFormattedMessage).reduce("", (a, b) -> a + "\n" + b);
            assertThat(filterLogs)
                    .contains("owner-jwt-9")
                    .contains("/api/owners/profile")
                    .contains("IllegalArgumentException")
                    .doesNotContain("jwt-owner@example.com")
                    .doesNotContain(fakeToken)
                    .doesNotContain("fake-raw-jwt-payload");
        } finally {
            seederLogger.detachAppender(seederAppender);
            filterLogger.detachAppender(filterAppender);
        }
    }

    @Test
    void v2OnlyVerificationAndRegistrationTransactionsFailClosedOnAmbiguousCommitAndRetryTransientError() {
        OtpCryptoService crypto = new OtpCryptoService(TEST_OTP_SECRET, TEST_JWT_SECRET);
        String challengeId = crypto.generateChallengeId();
        assertThat(challengeId).matches("^[0-9a-f]{32}$");
        String otp = "123456";
        String legacySha256 = "8d969eef6ecad3c29a3a629280e686cf0c3f5d5a86aff3ca12020c923adc6c92";
        assertThat(crypto.verifyEncodedV2Otp(OtpPurpose.REGISTRATION, challengeId, "a@example.com", legacySha256, otp)).isFalse();

        String v2Hash = crypto.createEncodedChallengeHash(OtpPurpose.REGISTRATION, challengeId, "a@example.com", otp);
        assertThat(crypto.verifyEncodedV2Otp(OtpPurpose.REGISTRATION, challengeId, "a@example.com", v2Hash, otp)).isTrue();
        assertThat(crypto.verifyEncodedV2Otp(OtpPurpose.REGISTRATION, crypto.generateChallengeId(), "a@example.com", v2Hash, otp)).isFalse();

        // Ambiguous commit (UnknownTransactionCommitResult) must fail closed without retrying
        MongoTemplate mongo = mock(MongoTemplate.class);
        OwnerRepository ownerRepo = mock(OwnerRepository.class);
        AdminRepository adminRepo = mock(AdminRepository.class);
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());

        PendingRegistration pending = new PendingRegistration();
        pending.setId(challengeId);
        pending.setEmail("a@example.com");
        pending.setName("Alice");
        pending.setPasswordHash("bcrypt-hash");
        pending.setOtpHash(v2Hash);
        pending.setOtpExpiry(System.currentTimeMillis() + 60_000L);
        pending.setExpiresAt(java.time.Instant.now().plusSeconds(3600));
        when(mongo.findOne(any(Query.class), org.mockito.ArgumentMatchers.eq(PendingRegistration.class))).thenReturn(pending);
        when(encoder.matches("StrongPass!1", "bcrypt-hash")).thenReturn(true);
        when(adminRepo.existsByEmailIgnoreCase("a@example.com")).thenReturn(false);
        when(ownerRepo.existsByEmailIgnoreCase("a@example.com")).thenReturn(false);
        when(mongo.findAndRemove(any(Query.class), org.mockito.ArgumentMatchers.eq(PendingRegistration.class))).thenReturn(pending);

        BsonDocument unknownDoc = new BsonDocument("ok", new BsonInt32(0))
                .append("code", new BsonInt32(50))
                .append("errmsg", new BsonString("commit timeout"))
                .append("errorLabels", new BsonArray(java.util.List.of(new BsonString("UnknownTransactionCommitResult"))));
        MongoCommandException unknownEx = new MongoCommandException(unknownDoc, new ServerAddress("127.0.0.1", 27017));
        when(mongo.insert(any(Owner.class))).thenThrow(unknownEx);

        OwnerService service = new OwnerService(
                ownerRepo, adminRepo, mock(JwtService.class), mock(CloudinaryService.class),
                mock(EmailService.class), encoder, mongo, crypto, mock(OtpRateLimitService.class), txManager);

        com.studentpg.modules.owner.dto.request.OwnerRegisterVerifyRequest verifyReq =
                new com.studentpg.modules.owner.dto.request.OwnerRegisterVerifyRequest(
                        "a@example.com", challengeId, otp, "StrongPass!1");
        assertThatThrownBy(() -> service.verifyOwnerRegistrationResult(verifyReq))
                .isInstanceOf(com.studentpg.common.exception.ServiceUnavailableException.class)
                .hasMessageContaining("Unable to confirm registration");
        org.mockito.Mockito.verify(mongo, org.mockito.Mockito.times(1)).insert(any(Owner.class));

        // TransientTransactionError retries and succeeds once the write clears
        BsonDocument transientDoc = new BsonDocument("ok", new BsonInt32(0))
                .append("code", new BsonInt32(112))
                .append("errmsg", new BsonString("write conflict"))
                .append("errorLabels", new BsonArray(java.util.List.of(new BsonString("TransientTransactionError"))));
        MongoCommandException transientEx = new MongoCommandException(transientDoc, new ServerAddress("127.0.0.1", 27017));
        Owner created = new Owner();
        created.setId("owner-tx-ok");
        created.setEmail("a@example.com");
        org.mockito.Mockito.reset(mongo);
        when(mongo.findOne(any(Query.class), org.mockito.ArgumentMatchers.eq(PendingRegistration.class))).thenReturn(pending);
        when(mongo.findAndRemove(any(Query.class), org.mockito.ArgumentMatchers.eq(PendingRegistration.class))).thenReturn(pending);
        when(mongo.insert(any(Owner.class))).thenThrow(transientEx).thenReturn(created);

        OwnerService.VerificationResult ok = service.verifyOwnerRegistrationResult(verifyReq);
        assertThat(ok.success()).isTrue();
        assertThat(ok.createdOwner()).isSameAs(created);
        org.mockito.Mockito.verify(mongo, org.mockito.Mockito.times(2)).insert(any(Owner.class));
    }
}
