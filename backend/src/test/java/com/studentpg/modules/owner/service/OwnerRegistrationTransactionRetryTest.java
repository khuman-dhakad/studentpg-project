package com.studentpg.modules.owner.service;

import com.mongodb.MongoCommandException;
import com.mongodb.ServerAddress;
import com.studentpg.common.exception.GlobalExceptionHandler;
import com.studentpg.common.exception.ServiceUnavailableException;
import com.studentpg.infrastructure.cloudinary.CloudinaryService;
import com.studentpg.infrastructure.email.EmailService;
import com.studentpg.modules.admin.repository.AdminRepository;
import com.studentpg.modules.owner.controller.OwnerController;
import com.studentpg.modules.owner.dto.request.OwnerRegisterVerifyRequest;
import com.studentpg.modules.owner.entity.Owner;
import com.studentpg.modules.owner.entity.PendingRegistration;
import com.studentpg.modules.owner.repository.OwnerRepository;
import com.studentpg.security.jwt.JwtService;
import org.bson.BsonArray;
import org.bson.BsonDocument;
import org.bson.BsonInt32;
import org.bson.BsonString;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.UncategorizedMongoDbException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class OwnerRegistrationTransactionRetryTest {

    private static MongoCommandException labeledMongoException(int code, String... labels) {
        BsonArray arr = new BsonArray();
        for (String label : labels) {
            arr.add(new BsonString(label));
        }
        BsonDocument doc = new BsonDocument("ok", new BsonInt32(0))
                .append("code", new BsonInt32(code))
                .append("errmsg", new BsonString("simulated error"))
                .append("errorLabels", arr);
        return new MongoCommandException(doc, new ServerAddress("127.0.0.1", 27017));
    }

    private static PendingRegistration samplePending() {
        PendingRegistration p = new PendingRegistration();
        p.setId("0123456789abcdef0123456789abcdef");
        p.setEmail("retry@example.com");
        p.setName("Retry Host");
        p.setPhone("9876543210");
        p.setWhatsappNumber("9876543210");
        p.setPasswordHash("$2a$10$syntheticHashValueForUnitTestOnly");
        return p;
    }

    private static OwnerService buildService(MongoTemplate mongoTemplate, PlatformTransactionManager txManager) {
        return new OwnerService(
                mock(OwnerRepository.class),
                mock(AdminRepository.class),
                mock(JwtService.class),
                mock(CloudinaryService.class),
                mock(EmailService.class),
                mock(PasswordEncoder.class),
                mongoTemplate,
                mock(OtpCryptoService.class),
                mock(OtpRateLimitService.class),
                txManager
        );
    }

    @Test
    void transientWriteConflictRetriesWithJitteredBackoffAndSucceedsOnFreshTransaction() {
        MongoTemplate mongoTemplate = mock(MongoTemplate.class);
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenAnswer(inv -> new SimpleTransactionStatus());

        PendingRegistration pending = samplePending();
        AtomicInteger attempts = new AtomicInteger();
        when(mongoTemplate.findAndRemove(any(Query.class), eq(PendingRegistration.class))).thenAnswer(inv -> {
            int n = attempts.incrementAndGet();
            if (n <= 2) {
                throw new DataIntegrityViolationException(
                        "WriteConflict",
                        labeledMongoException(112, "TransientTransactionError")
                );
            }
            return pending;
        });
        when(mongoTemplate.exists(any(Query.class), eq("admins"))).thenReturn(false);
        when(mongoTemplate.exists(any(Query.class), eq("owners"))).thenReturn(false);
        when(mongoTemplate.insert(any(Owner.class))).thenAnswer(inv -> inv.getArgument(0));

        List<Long> delays = new ArrayList<>();
        OwnerService service = buildService(mongoTemplate, txManager);
        Owner created = service.executeAtomicRegistrationTransaction(
                pending,
                pending.getEmail(),
                pending.getId(),
                "v2:hash",
                1_000_000L,
                System::nanoTime,
                delays::add
        );

        assertThat(created).isNotNull();
        assertThat(created.getEmail()).isEqualTo("retry@example.com");
        assertThat(attempts.get()).isEqualTo(3);
        assertThat(delays).hasSize(2);
        assertThat(delays.get(0)).isBetween(7L, 15L);
        assertThat(delays.get(1)).isBetween(15L, 30L);
    }

    @Test
    void exhaustedTransientRetriesThrowsServiceUnavailableAfterMaxAttempts() {
        MongoTemplate mongoTemplate = mock(MongoTemplate.class);
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenAnswer(inv -> new SimpleTransactionStatus());

        AtomicInteger attempts = new AtomicInteger();
        when(mongoTemplate.findAndRemove(any(Query.class), eq(PendingRegistration.class))).thenAnswer(inv -> {
            attempts.incrementAndGet();
            throw new UncategorizedMongoDbException(
                    "WriteConflict",
                    labeledMongoException(112, "TransientTransactionError")
            );
        });

        List<Long> delays = new ArrayList<>();
        AtomicLong clock = new AtomicLong(0L);
        OwnerService service = buildService(mongoTemplate, txManager);
        PendingRegistration pending = samplePending();

        assertThatThrownBy(() -> service.executeAtomicRegistrationTransaction(
                pending,
                pending.getEmail(),
                pending.getId(),
                "v2:hash",
                1_000_000L,
                clock::get,
                ms -> {
                    delays.add(ms);
                    clock.addAndGet(TimeUnit.MILLISECONDS.toNanos(ms));
                }
        ))
                .isInstanceOf(ServiceUnavailableException.class)
                .hasMessage(OwnerService.REGISTRATION_TEMP_UNAVAILABLE_MESSAGE);

        assertThat(attempts.get()).isEqualTo(OwnerService.MAX_TX_TRANSIENT_RETRIES + 1);
        assertThat(delays).hasSize(OwnerService.MAX_TX_TRANSIENT_RETRIES);
        assertThat(delays).allSatisfy(d -> assertThat(d).isBetween(1L, OwnerService.TX_RETRY_MAX_BACKOFF_MS));
    }

    @Test
    void retryDurationBudgetStopsRetryingBeforeMaxAttempts() {
        MongoTemplate mongoTemplate = mock(MongoTemplate.class);
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenAnswer(inv -> new SimpleTransactionStatus());

        AtomicInteger attempts = new AtomicInteger();
        when(mongoTemplate.findAndRemove(any(Query.class), eq(PendingRegistration.class))).thenAnswer(inv -> {
            attempts.incrementAndGet();
            throw new DataIntegrityViolationException(
                    "WriteConflict",
                    labeledMongoException(112, "TransientTransactionError")
            );
        });

        AtomicLong clock = new AtomicLong(0L);
        List<Long> delays = new ArrayList<>();
        OwnerService service = buildService(mongoTemplate, txManager);
        PendingRegistration pending = samplePending();

        assertThatThrownBy(() -> service.executeAtomicRegistrationTransaction(
                pending,
                pending.getEmail(),
                pending.getId(),
                "v2:hash",
                1_000_000L,
                clock::get,
                ms -> {
                    delays.add(ms);
                    // Simulate slow cluster consuming the entire 2000ms budget after first sleep.
                    clock.addAndGet(TimeUnit.MILLISECONDS.toNanos(OwnerService.MAX_TX_RETRY_DURATION_MS + 10L));
                }
        ))
                .isInstanceOf(ServiceUnavailableException.class)
                .hasMessage(OwnerService.REGISTRATION_TEMP_UNAVAILABLE_MESSAGE);

        assertThat(attempts.get()).isEqualTo(2);
        assertThat(delays).hasSize(1);
    }

    @Test
    void duplicateKeyAndNonRetryableErrorsDoNotRetry() {
        MongoTemplate mongoTemplate = mock(MongoTemplate.class);
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenAnswer(inv -> new SimpleTransactionStatus());

        PendingRegistration pending = samplePending();
        AtomicInteger dupAttempts = new AtomicInteger();
        when(mongoTemplate.findAndRemove(any(Query.class), eq(PendingRegistration.class))).thenReturn(pending);
        when(mongoTemplate.exists(any(Query.class), eq("admins"))).thenReturn(false);
        when(mongoTemplate.exists(any(Query.class), eq("owners"))).thenReturn(false);
        when(mongoTemplate.insert(any(Owner.class))).thenAnswer(inv -> {
            dupAttempts.incrementAndGet();
            throw new DuplicateKeyException("E11000 duplicate key");
        });

        List<Long> delays = new ArrayList<>();
        OwnerService service = buildService(mongoTemplate, txManager);
        Owner dupResult = service.executeAtomicRegistrationTransaction(
                pending, pending.getEmail(), pending.getId(), "v2:hash", 1_000_000L, System::nanoTime, delays::add);
        assertThat(dupResult).isNull();
        assertThat(dupAttempts.get()).isEqualTo(1);
        assertThat(delays).isEmpty();

        AtomicInteger nonRetryAttempts = new AtomicInteger();
        when(mongoTemplate.insert(any(Owner.class))).thenAnswer(inv -> {
            nonRetryAttempts.incrementAndGet();
            throw new IllegalStateException("permanent failure");
        });
        assertThatThrownBy(() -> service.executeAtomicRegistrationTransaction(
                pending, pending.getEmail(), pending.getId(), "v2:hash", 1_000_000L, System::nanoTime, delays::add))
                .isInstanceOf(ServiceUnavailableException.class)
                .hasMessage(OwnerService.REGISTRATION_TEMP_UNAVAILABLE_MESSAGE);
        assertThat(nonRetryAttempts.get()).isEqualTo(1);
        assertThat(delays).isEmpty();
    }

    @Test
    void unknownTransactionCommitResultFailsClosedWithoutRetryingEvenWithTransientLabel() {
        MongoTemplate mongoTemplate = mock(MongoTemplate.class);
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenAnswer(inv -> new SimpleTransactionStatus());

        AtomicInteger attempts = new AtomicInteger();
        when(mongoTemplate.findAndRemove(any(Query.class), eq(PendingRegistration.class))).thenAnswer(inv -> {
            attempts.incrementAndGet();
            throw new TransactionSystemException(
                    "commit unknown",
                    labeledMongoException(50, "UnknownTransactionCommitResult", "TransientTransactionError")
            );
        });

        List<Long> delays = new ArrayList<>();
        OwnerService service = buildService(mongoTemplate, txManager);
        PendingRegistration pending = samplePending();

        assertThatThrownBy(() -> service.executeAtomicRegistrationTransaction(
                pending, pending.getEmail(), pending.getId(), "v2:hash", 1_000_000L, System::nanoTime, delays::add))
                .isInstanceOf(ServiceUnavailableException.class)
                .hasMessage(OwnerService.REGISTRATION_AMBIGUOUS_COMMIT_MESSAGE);

        assertThat(attempts.get()).isEqualTo(1);
        assertThat(delays).isEmpty();
    }

    @Test
    void threadInterruptionDuringBackoffRestoresInterruptFlagAndStopsRetrying() {
        MongoTemplate mongoTemplate = mock(MongoTemplate.class);
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenAnswer(inv -> new SimpleTransactionStatus());

        AtomicInteger attempts = new AtomicInteger();
        when(mongoTemplate.findAndRemove(any(Query.class), eq(PendingRegistration.class))).thenAnswer(inv -> {
            attempts.incrementAndGet();
            throw new DataIntegrityViolationException(
                    "WriteConflict",
                    labeledMongoException(112, "TransientTransactionError")
            );
        });

        OwnerService service = buildService(mongoTemplate, txManager);
        PendingRegistration pending = samplePending();
        try {
            assertThatThrownBy(() -> service.executeAtomicRegistrationTransaction(
                    pending,
                    pending.getEmail(),
                    pending.getId(),
                    "v2:hash",
                    1_000_000L,
                    System::nanoTime,
                    ms -> { throw new InterruptedException("stop"); }
            ))
                    .isInstanceOf(ServiceUnavailableException.class)
                    .hasMessage(OwnerService.REGISTRATION_TEMP_UNAVAILABLE_MESSAGE);

            assertThat(attempts.get()).isEqualTo(1);
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void cyclicCauseChainTerminatesSafely() {
        RuntimeException a = new RuntimeException("a");
        RuntimeException b = new RuntimeException("b", a);
        a.initCause(b);
        assertThat(OwnerService.hasMongoErrorLabel(a, "TransientTransactionError")).isFalse();
    }

    @Test
    void ownerControllerMapsExhaustedRetryTo503LossTo400AndOnlySetsCookieOnConfirmedSuccess() throws Exception {
        OwnerService ownerService = mock(OwnerService.class);
        JwtService jwtService = mock(JwtService.class);
        when(jwtService.generateToken(eq("ok@example.com"), eq(0L))).thenReturn("jwt-token-mock");

        com.studentpg.security.util.AuthCookieHelper cookieHelper =
                new com.studentpg.security.util.AuthCookieHelper(false, "Lax", "", 3600000L);
        com.studentpg.security.csrf.CsrfTokenService csrfService =
                new com.studentpg.security.csrf.CsrfTokenService();
        csrfService.validateAndInitKey(
                "test-csrf-hmac-secret-for-retry-test-at-least-32-bytes-long-2026",
                "test-jwt-secret-distinct",
                "test-otp-secret-distinct"
        );
        OwnerController controller = new OwnerController(ownerService, jwtService, cookieHelper, csrfService);

        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        String body = "{\"email\":\"ok@example.com\",\"challengeId\":\"0123456789abcdef0123456789abcdef\",\"otp\":\"123456\",\"password\":\"StrongPass!1\"}";

        when(ownerService.verifyOwnerRegistrationResult(any(OwnerRegisterVerifyRequest.class)))
                .thenThrow(new ServiceUnavailableException(OwnerService.REGISTRATION_TEMP_UNAVAILABLE_MESSAGE));
        mvc.perform(post("/api/owners/verify-registration").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
                .andExpect(jsonPath("$.status").value(503))
                .andExpect(jsonPath("$.message").value(OwnerService.REGISTRATION_TEMP_UNAVAILABLE_MESSAGE));

        when(ownerService.verifyOwnerRegistrationResult(any(OwnerRegisterVerifyRequest.class)))
                .thenReturn(new OwnerService.VerificationResult(false, OwnerService.GENERIC_VERIFY_REG_FAIL_MESSAGE, null));
        mvc.perform(post("/api/owners/verify-registration").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
                .andExpect(jsonPath("$.message").value(OwnerService.GENERIC_VERIFY_REG_FAIL_MESSAGE));

        Owner created = new Owner();
        created.setEmail("ok@example.com");
        created.setTokenVersion(0L);
        when(ownerService.verifyOwnerRegistrationResult(any(OwnerRegisterVerifyRequest.class)))
                .thenReturn(new OwnerService.VerificationResult(true, "Email verified successfully. You can now log in.", created));
        mvc.perform(post("/api/owners/verify-registration").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("access_token=jwt-token-mock")));
    }
}
