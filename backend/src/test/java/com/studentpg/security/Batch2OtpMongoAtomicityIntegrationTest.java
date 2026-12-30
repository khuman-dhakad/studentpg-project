package com.studentpg.security;

import com.studentpg.common.exception.ConflictException;
import com.studentpg.common.exception.RateLimitExceededException;
import com.studentpg.infrastructure.cloudinary.CloudinaryService;
import com.studentpg.infrastructure.email.EmailService;
import com.studentpg.modules.admin.entity.Admin;
import com.studentpg.modules.admin.repository.AdminRepository;
import com.studentpg.modules.auth.dto.request.LoginRequest;
import com.studentpg.modules.auth.service.AuthService;
import com.studentpg.modules.owner.dto.request.ChangePasswordRequest;
import com.studentpg.modules.owner.dto.request.ForgotPasswordRequest;
import com.studentpg.modules.owner.dto.request.OwnerRegisterRequest;
import com.studentpg.modules.owner.dto.request.OwnerRegisterVerifyRequest;
import com.studentpg.modules.owner.dto.request.ResendRegistrationOtpRequest;
import com.studentpg.modules.owner.dto.request.ResetPasswordRequest;
import com.studentpg.modules.owner.dto.request.UpdateOwnerProfileRequest;
import com.studentpg.modules.owner.dto.request.VerifyEmailChangeRequest;
import com.studentpg.modules.owner.entity.Owner;
import com.studentpg.modules.owner.entity.PendingRegistration;
import com.studentpg.modules.owner.entity.VerificationStatus;
import com.studentpg.modules.owner.repository.OwnerRepository;
import com.studentpg.modules.owner.service.OtpCryptoService;
import com.studentpg.modules.owner.service.OtpPurpose;
import com.studentpg.modules.owner.service.OtpRateLimitService;
import com.studentpg.modules.owner.service.OwnerService;
import com.studentpg.modules.pg.entity.PG;
import com.studentpg.modules.pg.entity.PGImage;
import com.studentpg.modules.pg.entity.UnassignedImageUpload;
import com.studentpg.modules.pg.repository.PGRepository;
import com.studentpg.modules.pg.repository.UnassignedImageUploadRepository;
import com.studentpg.modules.pg.service.PGService;
import com.studentpg.security.jwt.JwtService;
import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.data.mongo.DataMongoTest;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.MongoTransactionManager;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Real local MongoDB replica-set integration & concurrency tests for Batch 2 OTP,
 * pending_registrations isolation, MongoDB transactions, and authorization race guards.
 */
@DataMongoTest
@ActiveProfiles("test")
class Batch2OtpMongoAtomicityIntegrationTest {

    private static final String TEST_OTP_SECRET = "batch2-mongo-otp-hmac-secret-at-least-32-bytes-2026";
    private static final String TEST_JWT_SECRET = "batch2-mongo-jwt-secret-distinct-at-least-64-bytes-long-2026";

    private record PendingReg(String challengeId, String otp) {}

    @Autowired private MongoTemplate mongoTemplate;
    @Autowired private OwnerRepository ownerRepository;
    @Autowired private AdminRepository adminRepository;

    private EmailService emailService;
    private PasswordEncoder passwordEncoder;
    private OtpCryptoService cryptoService;
    private OtpRateLimitService rateLimitService;
    private MongoTransactionManager transactionManager;
    private OwnerService ownerService;

    @BeforeEach
    void setUp() {
        mongoTemplate.dropCollection("owners");
        mongoTemplate.dropCollection("admins");
        mongoTemplate.dropCollection("pending_registrations");
        mongoTemplate.dropCollection(OtpRateLimitService.COLLECTION_NAME);
        // Ensure unique email index and pre-created collections (required before multi-doc tx on MongoDB).
        mongoTemplate.indexOps("owners").createIndex(
                new Index().on("email", Sort.Direction.ASC).unique().named("email_unique_idx"));
        mongoTemplate.createCollection("admins");
        mongoTemplate.createCollection("pending_registrations");

        emailService = mock(EmailService.class);
        passwordEncoder = new BCryptPasswordEncoder(4);
        cryptoService = new OtpCryptoService(TEST_OTP_SECRET, TEST_JWT_SECRET);
        rateLimitService = new OtpRateLimitService(mongoTemplate, cryptoService);
        transactionManager = new MongoTransactionManager(mongoTemplate.getMongoDatabaseFactory());
        ownerService = new OwnerService(
                ownerRepository, adminRepository, mock(JwtService.class),
                mock(CloudinaryService.class), emailService, passwordEncoder,
                mongoTemplate, cryptoService, rateLimitService, transactionManager);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private void authenticate(String email) {
        TestingAuthenticationToken auth = new TestingAuthenticationToken(email, "pw", "ROLE_OWNER");
        auth.setAuthenticated(true);
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    private void ageRegistrationCooldown(String email) {
        String bucketId = cryptoService.computeRateLimitId(OtpPurpose.REGISTRATION, email);
        mongoTemplate.getCollection(OtpRateLimitService.COLLECTION_NAME).updateOne(
                new Document("_id", bucketId),
                new Document("$set", new Document("lastSentAt", System.currentTimeMillis() - 120_000L)));
    }

    private PendingReg registerAndCapture(String name, String email, String phone, String password) {
        AtomicReference<String> capturedOtp = new AtomicReference<>();
        doAnswer(inv -> {
            capturedOtp.set(inv.getArgument(1));
            return null;
        }).when(emailService).sendRegistrationOtpEmail(eq(email), anyString(), eq(name));
        OwnerService.RegistrationResult res = ownerService.registerOwnerWithChallenge(
                new OwnerRegisterRequest(name, email, password, phone, phone));
        assertThat(res.message()).isEqualTo(OwnerService.GENERIC_REGISTER_MESSAGE);
        assertThat(res.challengeId()).matches("^[0-9a-f]{32}$");
        assertThat(capturedOtp.get()).matches("^\\d{6}$");
        return new PendingReg(res.challengeId(), capturedOtp.get());
    }

    private String wrongOtp(String realOtp) {
        return "000000".equals(realOtp) ? "111111" : "000000";
    }

    private OwnerRepository interceptFirstFindByEmail(String targetEmail, Runnable onFirstRead) {
        AtomicInteger readCount = new AtomicInteger();
        return (OwnerRepository) java.lang.reflect.Proxy.newProxyInstance(
                OwnerRepository.class.getClassLoader(),
                new Class<?>[]{OwnerRepository.class},
                (proxy, method, args) -> {
                    Object result = method.invoke(ownerRepository, args);
                    if ("findByEmailIgnoreCase".equals(method.getName())
                            && args != null && args.length == 1
                            && targetEmail.equalsIgnoreCase(String.valueOf(args[0]))
                            && readCount.incrementAndGet() == 1) {
                        onFirstRead.run();
                    }
                    return result;
                }
        );
    }

    @Test
    void preRegistrationTakeoverIsBlockedAndVictimCompletesIndependentRegistration() {
        String email = "victim@example.com";
        // 1. Attacker pre-registers victim's email with attacker credentials.
        PendingReg attacker = registerAndCapture("Attacker PG", email, "9999999999", "AttackerPass!99");
        assertThat(ownerRepository.findByEmailIgnoreCase(email)).isEmpty();

        // 2. Victim registers independently after cooldown with victim credentials.
        ageRegistrationCooldown(email);
        PendingReg victim = registerAndCapture("Victim PG", email, "9876543210", "VictimPass!1");
        assertThat(victim.challengeId()).isNotEqualTo(attacker.challengeId());
        assertThat(ownerRepository.findByEmailIgnoreCase(email)).isEmpty();

        // Verify both pending challenges exist independently without overwriting each other.
        PendingRegistration attackerDoc = mongoTemplate.findById(attacker.challengeId(), PendingRegistration.class);
        PendingRegistration victimDoc = mongoTemplate.findById(victim.challengeId(), PendingRegistration.class);
        assertThat(attackerDoc.getName()).isEqualTo("Attacker PG");
        assertThat(victimDoc.getName()).isEqualTo("Victim PG");
        assertThat(passwordEncoder.matches("AttackerPass!99", attackerDoc.getPasswordHash())).isTrue();
        assertThat(passwordEncoder.matches("VictimPass!1", victimDoc.getPasswordHash())).isTrue();

        // 3. Challenge substitution, OTP substitution, and password mismatch MUST all fail.
        assertThat(ownerService.verifyOwnerRegistration(
                new OwnerRegisterVerifyRequest(email, attacker.challengeId(), attacker.otp(), "VictimPass!1")))
                .isEqualTo(OwnerService.GENERIC_VERIFY_REG_FAIL_MESSAGE);
        assertThat(ownerService.verifyOwnerRegistration(
                new OwnerRegisterVerifyRequest(email, victim.challengeId(), attacker.otp(), "VictimPass!1")))
                .isEqualTo(OwnerService.GENERIC_VERIFY_REG_FAIL_MESSAGE);
        assertThat(ownerService.verifyOwnerRegistration(
                new OwnerRegisterVerifyRequest(email, attacker.challengeId(), victim.otp(), "VictimPass!1")))
                .isEqualTo(OwnerService.GENERIC_VERIFY_REG_FAIL_MESSAGE);
        assertThat(ownerRepository.findByEmailIgnoreCase(email)).isEmpty();

        // 4. Victim completes verification with their own exact challengeId + OTP + password.
        OwnerService.VerificationResult created = ownerService.verifyOwnerRegistrationResult(
                new OwnerRegisterVerifyRequest(email, victim.challengeId(), victim.otp(), "VictimPass!1"));
        assertThat(created.success()).isTrue();
        assertThat(created.createdOwner()).isNotNull();

        Owner saved = ownerRepository.findByEmailIgnoreCase(email).orElseThrow();
        assertThat(saved.getName()).isEqualTo("Victim PG");
        assertThat(saved.getPhone()).isEqualTo("9876543210");
        assertThat(saved.isEmailVerified()).isTrue();
        assertThat(saved.isActive()).isTrue();
        assertThat(passwordEncoder.matches("VictimPass!1", saved.getPassword())).isTrue();
        assertThat(passwordEncoder.matches("AttackerPass!99", saved.getPassword())).isFalse();

        // All competing pending registrations for the email were atomically removed.
        assertThat(mongoTemplate.find(Query.query(Criteria.where("email").is(email)), PendingRegistration.class)).isEmpty();

        // 5. Attacker cannot verify stale challenge or log in with attacker password.
        assertThat(ownerService.verifyOwnerRegistration(
                new OwnerRegisterVerifyRequest(email, attacker.challengeId(), attacker.otp(), "AttackerPass!99")))
                .isEqualTo(OwnerService.GENERIC_VERIFY_REG_FAIL_MESSAGE);

        JwtService jwtMock = mock(JwtService.class);
        AuthService authService = new AuthService(adminRepository, ownerRepository, passwordEncoder, jwtMock, mongoTemplate);
        LoginRequest attackerLogin = new LoginRequest();
        attackerLogin.setEmail(email);
        attackerLogin.setPassword("AttackerPass!99");
        assertThatThrownBy(() -> authService.login(attackerLogin)).isInstanceOf(BadCredentialsException.class);
        verify(jwtMock, never()).generateToken(anyString(), any(Long.class));
    }

    @Test
    void resendTargetsExactChallengeCannotSwitchCredentialsAndRespectsAggregateQuota() {
        String email = "quota@example.com";
        PendingReg first = registerAndCapture("First PG", email, "9876543210", "FirstPass!1");
        ageRegistrationCooldown(email);
        PendingReg second = registerAndCapture("Second PG", email, "9876543211", "SecondPass!1");
        ageRegistrationCooldown(email);

        // Resending targets ONLY `first`, preserves its password/name/phone, and leaves `second` intact.
        AtomicReference<String> resentOtp = new AtomicReference<>();
        doAnswer(inv -> {
            resentOtp.set(inv.getArgument(1));
            return null;
        }).when(emailService).sendRegistrationOtpEmail(eq(email), anyString(), eq("First PG"));
        assertThat(ownerService.resendRegistrationOtp(new ResendRegistrationOtpRequest(email, first.challengeId())))
                .isEqualTo(OwnerService.GENERIC_RESEND_MESSAGE);

        PendingRegistration firstAfter = mongoTemplate.findById(first.challengeId(), PendingRegistration.class);
        assertThat(firstAfter.getName()).isEqualTo("First PG");
        assertThat(passwordEncoder.matches("FirstPass!1", firstAfter.getPasswordHash())).isTrue();

        // Old OTP for first challenge is invalidated; second challenge OTP stays valid.
        assertThat(ownerService.verifyOwnerRegistration(
                new OwnerRegisterVerifyRequest(email, first.challengeId(), first.otp(), "FirstPass!1")))
                .isEqualTo(OwnerService.GENERIC_VERIFY_REG_FAIL_MESSAGE);

        // Aggregate rolling-hour quota counts ALL initial registrations + resends together (3 used -> 2 more allowed -> 6th blocked).
        ageRegistrationCooldown(email);
        assertThat(ownerService.resendRegistrationOtp(new ResendRegistrationOtpRequest(email, second.challengeId())))
                .isEqualTo(OwnerService.GENERIC_RESEND_MESSAGE);
        ageRegistrationCooldown(email);
        assertThat(ownerService.resendRegistrationOtp(new ResendRegistrationOtpRequest(email, first.challengeId())))
                .isEqualTo(OwnerService.GENERIC_RESEND_MESSAGE);
        ageRegistrationCooldown(email);

        reset(emailService);
        assertThat(ownerService.resendRegistrationOtp(new ResendRegistrationOtpRequest(email, first.challengeId())))
                .isEqualTo(OwnerService.GENERIC_RESEND_MESSAGE);
        assertThat(ownerService.registerOwner(
                new OwnerRegisterRequest("Sixth Try", email, "SixthPass!1", "9876543212", "")))
                .isEqualTo(OwnerService.GENERIC_REGISTER_MESSAGE);
        verify(emailService, never()).sendRegistrationOtpEmail(anyString(), anyString(), any());
    }

    @Test
    void registrationOtpEnforcesFiveAttemptCapEvenUnderConcurrencyAndInvalidatesChallenge() throws Exception {
        PendingReg reg = registerAndCapture("Alice Host", "cap@example.com", "9876543210", "StrongPass!1");
        String bad = wrongOtp(reg.otp());

        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(10);
        try {
            List<Future<String>> futures = new ArrayList<>();
            for (int i = 0; i < 10; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return ownerService.verifyOwnerRegistration(
                            new OwnerRegisterVerifyRequest("cap@example.com", reg.challengeId(), bad, "StrongPass!1"));
                }));
            }
            start.countDown();
            for (Future<String> f : futures) {
                assertThat(f.get()).isEqualTo(OwnerService.GENERIC_VERIFY_REG_FAIL_MESSAGE);
            }
        } finally {
            pool.shutdownNow();
        }

        PendingRegistration after = mongoTemplate.findById(reg.challengeId(), PendingRegistration.class);
        assertThat(after.getOtpAttempts()).isEqualTo(5);
        assertThat(after.getOtpHash()).isNull();
        assertThat(ownerRepository.findByEmailIgnoreCase("cap@example.com")).isEmpty();

        // Even the genuine OTP + password cannot verify after 5 failed attempts.
        assertThat(ownerService.verifyOwnerRegistration(
                new OwnerRegisterVerifyRequest("cap@example.com", reg.challengeId(), reg.otp(), "StrongPass!1")))
                .isEqualTo(OwnerService.GENERIC_VERIFY_REG_FAIL_MESSAGE);
    }

    private static List<OwnerService.VerificationResult> collectAllWorkersGracefully(
            ExecutorService pool,
            List<Future<OwnerService.VerificationResult>> futures,
            String caseLabel
    ) throws InterruptedException {
        List<OwnerService.VerificationResult> outcomes = new ArrayList<>();
        List<Throwable> appFailures = new ArrayList<>();
        List<String> infraFailures = new ArrayList<>();

        // Do not interrupt healthy competing transactions if one worker fails.
        pool.shutdown();
        boolean terminated = pool.awaitTermination(30, java.util.concurrent.TimeUnit.SECONDS);
        if (!terminated) {
            infraFailures.add(caseLabel + ": workers did not finish within 30s graceful window; forcing emergency shutdown");
            pool.shutdownNow();
            if (!pool.awaitTermination(5, java.util.concurrent.TimeUnit.SECONDS)) {
                infraFailures.add(caseLabel + ": workers did not terminate after emergency shutdown");
            }
        }

        for (int i = 0; i < futures.size(); i++) {
            Future<OwnerService.VerificationResult> f = futures.get(i);
            if (!f.isDone()) {
                infraFailures.add(caseLabel + ": worker " + i + " remained incomplete");
                continue;
            }
            try {
                outcomes.add(f.get());
            } catch (java.util.concurrent.ExecutionException ex) {
                appFailures.add(ex.getCause() != null ? ex.getCause() : ex);
            } catch (java.util.concurrent.CancellationException ex) {
                infraFailures.add(caseLabel + ": worker " + i + " was cancelled: " + ex.getMessage());
            }
        }

        assertThat(infraFailures)
                .as("%s test infrastructure failures", caseLabel)
                .isEmpty();
        assertThat(appFailures)
                .as("%s unexpected application failures (%s)", caseLabel, appFailures)
                .isEmpty();
        return outcomes;
    }

    @Test
    void concurrentVerificationAndCompetingChallengesCreateExactlyOneOwner() throws Exception {
        // Case A: 10 threads verify the same valid challenge concurrently -> exactly 1 owner created.
        PendingReg reg = registerAndCapture("Alice Host", "once@example.com", "9876543210", "StrongPass!1");
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(10);
        List<Future<OwnerService.VerificationResult>> futures = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            futures.add(pool.submit(() -> {
                start.await();
                return ownerService.verifyOwnerRegistrationResult(
                        new OwnerRegisterVerifyRequest("once@example.com", reg.challengeId(), reg.otp(), "StrongPass!1"));
            }));
        }
        start.countDown();
        List<OwnerService.VerificationResult> outcomes = collectAllWorkersGracefully(pool, futures, "Case A");

        long successes = outcomes.stream().filter(OwnerService.VerificationResult::success).count();
        List<OwnerService.VerificationResult> losses = outcomes.stream().filter(r -> !r.success()).toList();
        assertThat(successes).isEqualTo(1);
        assertThat(losses).hasSize(9);
        assertThat(losses).allSatisfy(loss -> {
            assertThat(loss.createdOwner()).isNull();
            assertThat(loss.message()).isEqualTo(OwnerService.GENERIC_VERIFY_REG_FAIL_MESSAGE);
        });
        List<Owner> onceOwners = mongoTemplate.find(Query.query(Criteria.where("email").is("once@example.com")), Owner.class);
        assertThat(onceOwners).hasSize(1);
        assertThat(onceOwners.get(0).isEmailVerified()).isTrue();
        assertThat(onceOwners.get(0).isActive()).isTrue();
        assertThat(onceOwners.get(0).getTokenVersion()).isEqualTo(0L);
        assertThat(mongoTemplate.count(Query.query(Criteria.where("email").is("once@example.com")), PendingRegistration.class))
                .isZero();

        // Case B: Two competing pending challenges for the same email verified simultaneously -> exactly 1 wins.
        PendingReg c1 = registerAndCapture("Host One", "dup@example.com", "9876543210", "PassOne!1");
        ageRegistrationCooldown("dup@example.com");
        PendingReg c2 = registerAndCapture("Host Two", "dup@example.com", "9876543211", "PassTwo!1");

        CountDownLatch raceStart = new CountDownLatch(1);
        ExecutorService racePool = Executors.newFixedThreadPool(2);
        List<Future<OwnerService.VerificationResult>> raceFutures = new ArrayList<>();
        raceFutures.add(racePool.submit(() -> {
            raceStart.await();
            return ownerService.verifyOwnerRegistrationResult(
                    new OwnerRegisterVerifyRequest("dup@example.com", c1.challengeId(), c1.otp(), "PassOne!1"));
        }));
        raceFutures.add(racePool.submit(() -> {
            raceStart.await();
            return ownerService.verifyOwnerRegistrationResult(
                    new OwnerRegisterVerifyRequest("dup@example.com", c2.challengeId(), c2.otp(), "PassTwo!1"));
        }));
        raceStart.countDown();
        List<OwnerService.VerificationResult> raceOutcomes = collectAllWorkersGracefully(racePool, raceFutures, "Case B");

        long raceWins = raceOutcomes.stream().filter(OwnerService.VerificationResult::success).count();
        List<OwnerService.VerificationResult> raceLosses = raceOutcomes.stream().filter(r -> !r.success()).toList();
        assertThat(raceWins).isEqualTo(1);
        assertThat(raceLosses).hasSize(1);
        assertThat(raceLosses.get(0).createdOwner()).isNull();
        assertThat(raceLosses.get(0).message()).isEqualTo(OwnerService.GENERIC_VERIFY_REG_FAIL_MESSAGE);
        List<Owner> dupOwners = mongoTemplate.find(Query.query(Criteria.where("email").is("dup@example.com")), Owner.class);
        assertThat(dupOwners).hasSize(1);
        assertThat(dupOwners.get(0).isEmailVerified()).isTrue();
        assertThat(dupOwners.get(0).isActive()).isTrue();
        assertThat(mongoTemplate.count(Query.query(Criteria.where("email").is("dup@example.com")), PendingRegistration.class))
                .isZero();
    }

    @Test
    void expiredAndConsumedChallengesCannotBeReused() {
        // Expired otpExpiry (even with future TTL expiresAt)
        PendingReg expOtp = registerAndCapture("Exp OTP", "exp-otp@example.com", "9876543210", "StrongPass!1");
        mongoTemplate.updateFirst(
                Query.query(Criteria.where("_id").is(expOtp.challengeId())),
                new Update().set("otpExpiry", System.currentTimeMillis() - 1000L),
                PendingRegistration.class);
        assertThat(ownerService.verifyOwnerRegistration(
                new OwnerRegisterVerifyRequest("exp-otp@example.com", expOtp.challengeId(), expOtp.otp(), "StrongPass!1")))
                .isEqualTo(OwnerService.GENERIC_VERIFY_REG_FAIL_MESSAGE);

        // Expired cleanup expiresAt (even with future otpExpiry — explicit expiry never relies on TTL)
        PendingReg expDoc = registerAndCapture("Exp Doc", "exp-doc@example.com", "9876543210", "StrongPass!1");
        mongoTemplate.updateFirst(
                Query.query(Criteria.where("_id").is(expDoc.challengeId())),
                new Update().set("expiresAt", Date.from(Instant.now().minusSeconds(60))),
                PendingRegistration.class);
        assertThat(ownerService.verifyOwnerRegistration(
                new OwnerRegisterVerifyRequest("exp-doc@example.com", expDoc.challengeId(), expDoc.otp(), "StrongPass!1")))
                .isEqualTo(OwnerService.GENERIC_VERIFY_REG_FAIL_MESSAGE);

        // Consumed challenge cannot be reused
        PendingReg valid = registerAndCapture("Once", "reused@example.com", "9876543210", "StrongPass!1");
        assertThat(ownerService.verifyOwnerRegistrationResult(
                new OwnerRegisterVerifyRequest("reused@example.com", valid.challengeId(), valid.otp(), "StrongPass!1")).success())
                .isTrue();
        assertThat(ownerService.verifyOwnerRegistrationResult(
                new OwnerRegisterVerifyRequest("reused@example.com", valid.challengeId(), valid.otp(), "StrongPass!1")).success())
                .isFalse();
    }

    @Test
    void legacyUnverifiedVerifiedAndSuspendedAccountsRemainProtected() {
        // 1. Legacy unverified Owner record (pre-Option-1) with valid OTP cannot be activated via email+OTP or register.
        String legacyEmail = "legacy-squat@example.com";
        String legacyOtp = "246810";
        Owner legacyOwner = new Owner();
        legacyOwner.setName("Legacy Squatter");
        legacyOwner.setEmail(legacyEmail);
        legacyOwner.setPhone("9999999999");
        legacyOwner.setPassword(passwordEncoder.encode("SquatterPass!9"));
        legacyOwner.setRole("OWNER");
        legacyOwner.setEmailVerified(false);
        legacyOwner.setActive(false);
        legacyOwner.setRegistrationOtpHash(cryptoService.createEncodedChallengeHash(
                OtpPurpose.REGISTRATION, "legacy-id", legacyEmail, legacyOtp));
        legacyOwner.setRegistrationOtpExpiry(System.currentTimeMillis() + 600_000L);
        mongoTemplate.insert(legacyOwner);

        reset(emailService);
        OwnerService.RegistrationResult victimAttempt = ownerService.registerOwnerWithChallenge(
                new OwnerRegisterRequest("Real Victim", legacyEmail, "VictimPass!1", "9876543210", ""));
        assertThat(victimAttempt.message()).isEqualTo(OwnerService.GENERIC_REGISTER_MESSAGE);
        assertThat(victimAttempt.challengeId()).matches("^[0-9a-f]{32}$");
        verify(emailService, never()).sendRegistrationOtpEmail(anyString(), anyString(), any());

        assertThat(ownerService.verifyOwnerRegistration(
                new OwnerRegisterVerifyRequest(legacyEmail, victimAttempt.challengeId(), legacyOtp, "SquatterPass!9")))
                .isEqualTo(OwnerService.GENERIC_VERIFY_REG_FAIL_MESSAGE);
        assertThat(ownerService.resendRegistrationOtp(
                new ResendRegistrationOtpRequest(legacyEmail, victimAttempt.challengeId())))
                .isEqualTo(OwnerService.GENERIC_RESEND_MESSAGE);
        verify(emailService, never()).sendRegistrationOtpEmail(anyString(), anyString(), any());

        // Safe password reset replaces squatter password & clears registrationOtp*, WITHOUT auto-activating.
        AtomicReference<String> resetOtp = new AtomicReference<>();
        doAnswer(inv -> {
            resetOtp.set(inv.getArgument(1));
            return null;
        }).when(emailService).sendOtpEmail(eq(legacyEmail), anyString());
        ForgotPasswordRequest fp = new ForgotPasswordRequest();
        fp.setEmail(legacyEmail);
        ownerService.forgotPassword(fp);
        ResetPasswordRequest rp = new ResetPasswordRequest();
        rp.setEmail(legacyEmail);
        rp.setOtp(resetOtp.get());
        rp.setNewPassword("OwnerChosen!2");
        assertThat(ownerService.resetPassword(rp)).isEqualTo("Password reset successfully.");

        Owner legacyAfter = ownerRepository.findByEmailIgnoreCase(legacyEmail).orElseThrow();
        assertThat(legacyAfter.isEmailVerified()).isFalse();
        assertThat(legacyAfter.isActive()).isFalse();
        assertThat(legacyAfter.getRegistrationOtpHash()).isNull();
        assertThat(passwordEncoder.matches("OwnerChosen!2", legacyAfter.getPassword())).isTrue();

        // 2. Existing verified AND suspended/disabled accounts remain completely unchanged.
        Owner suspended = new Owner();
        suspended.setName("Suspended Owner");
        suspended.setEmail("suspended@example.com");
        suspended.setPassword(passwordEncoder.encode("OrigSuspended!1"));
        suspended.setRole("OWNER");
        suspended.setEmailVerified(true);
        suspended.setActive(false);
        mongoTemplate.insert(suspended);

        reset(emailService);
        assertThat(ownerService.registerOwner(
                new OwnerRegisterRequest("Re-signup", "suspended@example.com", "NewPass!9", "9876543210", "")))
                .isEqualTo(OwnerService.GENERIC_REGISTER_MESSAGE);
        verify(emailService, never()).sendRegistrationOtpEmail(anyString(), anyString(), any());
        Owner suspendedAfter = ownerRepository.findByEmailIgnoreCase("suspended@example.com").orElseThrow();
        assertThat(suspendedAfter.isActive()).isFalse();
        assertThat(passwordEncoder.matches("OrigSuspended!1", suspendedAfter.getPassword())).isTrue();

        // Password reset on suspended account must NOT reactivate active=false.
        AtomicReference<String> suspResetOtp = new AtomicReference<>();
        doAnswer(inv -> {
            suspResetOtp.set(inv.getArgument(1));
            return null;
        }).when(emailService).sendOtpEmail(eq("suspended@example.com"), anyString());
        ForgotPasswordRequest suspFp = new ForgotPasswordRequest();
        suspFp.setEmail("suspended@example.com");
        ownerService.forgotPassword(suspFp);
        ResetPasswordRequest suspRp = new ResetPasswordRequest();
        suspRp.setEmail("suspended@example.com");
        suspRp.setOtp(suspResetOtp.get());
        suspRp.setNewPassword("UpdatedSusp!2");
        assertThat(ownerService.resetPassword(suspRp)).isEqualTo("Password reset successfully.");
        assertThat(ownerRepository.findByEmailIgnoreCase("suspended@example.com").orElseThrow().isActive()).isFalse();
    }

    @Test
    void concurrentFirstTimeRateLimitCreationEnforcesCooldownAndRollingHourAcrossInstances() throws Exception {
        long t0 = System.currentTimeMillis();
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger allowed = new AtomicInteger();
        ExecutorService pool = Executors.newFixedThreadPool(10);
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < 10; i++) {
                OtpRateLimitService instance = new OtpRateLimitService(mongoTemplate, cryptoService);
                futures.add(pool.submit(() -> {
                    try {
                        start.await();
                        if (instance.reserveOtpIssuance(OtpPurpose.REGISTRATION, "race@example.com", t0).isAllowed()) {
                            allowed.incrementAndGet();
                        }
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }));
            }
            start.countDown();
            for (Future<?> f : futures) {
                f.get();
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(allowed.get()).isEqualTo(1);

        OtpRateLimitService restarted = new OtpRateLimitService(mongoTemplate, cryptoService);
        assertThat(restarted.reserveOtpIssuance(OtpPurpose.REGISTRATION, "race@example.com", t0 + 30_000L).status())
                .isEqualTo(OtpRateLimitService.Status.COOLDOWN);

        List<Document> rawDocs = mongoTemplate.findAll(Document.class, OtpRateLimitService.COLLECTION_NAME);
        assertThat(rawDocs).hasSize(1);
        assertThat(rawDocs.get(0).toJson().toLowerCase()).doesNotContain("race@example.com");

        assertThat(restarted.reserveOtpIssuance(OtpPurpose.REGISTRATION, "race@example.com", t0 + 61_000L).isAllowed()).isTrue();
        assertThat(restarted.reserveOtpIssuance(OtpPurpose.REGISTRATION, "race@example.com", t0 + 122_000L).isAllowed()).isTrue();
        assertThat(restarted.reserveOtpIssuance(OtpPurpose.REGISTRATION, "race@example.com", t0 + 183_000L).isAllowed()).isTrue();
        assertThat(restarted.reserveOtpIssuance(OtpPurpose.REGISTRATION, "race@example.com", t0 + 244_000L).isAllowed()).isTrue();
        assertThat(restarted.reserveOtpIssuance(OtpPurpose.REGISTRATION, "race@example.com", t0 + 305_000L).status())
                .isEqualTo(OtpRateLimitService.Status.HOURLY_LIMIT);

        assertThat(restarted.reserveOtpIssuance(OtpPurpose.REGISTRATION, "race@example.com", t0 + 3_600_001L).isAllowed()).isTrue();
        assertThat(restarted.reserveOtpIssuance(OtpPurpose.REGISTRATION, "race@example.com", t0 + 3_660_500L).status())
                .isEqualTo(OtpRateLimitService.Status.HOURLY_LIMIT);
        assertThat(restarted.reserveOtpIssuance(OtpPurpose.REGISTRATION, "race@example.com", t0 + 3_661_001L).isAllowed()).isTrue();
    }

    @Test
    void failedInitialEmailDeliveryReturnsUniform201ResponseCountsTowardLimitsAndAllowsRetryAfterCooldown() {
        doThrow(new RuntimeException("provider down"))
                .when(emailService).sendRegistrationOtpEmail(eq("failmail@example.com"), anyString(), any());

        OwnerService.RegistrationResult first = ownerService.registerOwnerWithChallenge(
                new OwnerRegisterRequest("Alice", "failmail@example.com", "StrongPass!1", "9876543210", ""));
        assertThat(first.message()).isEqualTo(OwnerService.GENERIC_REGISTER_MESSAGE);
        assertThat(first.challengeId()).matches("^[0-9a-f]{32}$");
        assertThat(ownerRepository.findByEmailIgnoreCase("failmail@example.com")).isEmpty();
        assertThat(mongoTemplate.find(Query.query(Criteria.where("email").is("failmail@example.com")), PendingRegistration.class)).isEmpty();

        reset(emailService);
        String retryDuringCooldown = ownerService.registerOwner(
                new OwnerRegisterRequest("Alice", "failmail@example.com", "StrongPass!1", "9876543210", ""));
        assertThat(retryDuringCooldown).isEqualTo(OwnerService.GENERIC_REGISTER_MESSAGE);
        verify(emailService, never()).sendRegistrationOtpEmail(anyString(), anyString(), any());

        ageRegistrationCooldown("failmail@example.com");
        PendingReg retry = registerAndCapture("Alice", "failmail@example.com", "9876543210", "StrongPass!1");
        assertThat(ownerService.verifyOwnerRegistrationResult(
                new OwnerRegisterVerifyRequest("failmail@example.com", retry.challengeId(), retry.otp(), "StrongPass!1")).success())
                .isTrue();
    }

    @Test
    void purposeIsolationAndUniformAntiEnumerationResponsesWorkAcrossEndpoints() {
        Admin admin = new Admin("Admin", "admin@example.com", passwordEncoder.encode("AdminPass!1"), "ADMIN");
        adminRepository.save(admin);
        OwnerService.RegistrationResult adminReg = ownerService.registerOwnerWithChallenge(
                new OwnerRegisterRequest("Fake", "ADMIN@Example.com", "StrongPass!1", "9876543210", ""));
        assertThat(adminReg.message()).isEqualTo(OwnerService.GENERIC_REGISTER_MESSAGE);
        assertThat(adminReg.challengeId()).matches("^[0-9a-f]{32}$");
        assertThat(ownerRepository.findByEmailIgnoreCase("admin@example.com")).isEmpty();

        ForgotPasswordRequest fp = new ForgotPasswordRequest();
        fp.setEmail("nobody@example.com");
        assertThat(ownerService.forgotPassword(fp)).isEqualTo(OwnerService.GENERIC_FORGOT_PASSWORD_MESSAGE);
        assertThat(ownerService.resendRegistrationOtp(
                new ResendRegistrationOtpRequest("nobody@example.com", cryptoService.generateChallengeId())))
                .isEqualTo(OwnerService.GENERIC_RESEND_MESSAGE);

        PendingReg reg = registerAndCapture("Iso Host", "iso@example.com", "9876543210", "StrongPass!1");
        ResetPasswordRequest badResetWithRegOtp = new ResetPasswordRequest();
        badResetWithRegOtp.setEmail("iso@example.com");
        badResetWithRegOtp.setOtp(reg.otp());
        badResetWithRegOtp.setNewPassword("HackedPass!2");
        assertThat(ownerService.resetPassword(badResetWithRegOtp)).isEqualTo(OwnerService.GENERIC_RESET_FAIL_MESSAGE);
        assertThat(ownerService.verifyOwnerRegistrationResult(
                new OwnerRegisterVerifyRequest("iso@example.com", reg.challengeId(), reg.otp(), "StrongPass!1")).success())
                .isTrue();

        assertThat(ownerService.registerOwner(
                new OwnerRegisterRequest("Other", "iso@example.com", "OtherPass!1", "9876543210", "")))
                .isEqualTo(OwnerService.GENERIC_REGISTER_MESSAGE);
        assertThat(ownerService.resendRegistrationOtp(
                new ResendRegistrationOtpRequest("iso@example.com", reg.challengeId())))
                .isEqualTo(OwnerService.GENERIC_RESEND_MESSAGE);

        AtomicReference<String> resetOtp = new AtomicReference<>();
        doAnswer(inv -> {
            resetOtp.set(inv.getArgument(1));
            return null;
        }).when(emailService).sendOtpEmail(eq("iso@example.com"), anyString());
        ForgotPasswordRequest knownFp = new ForgotPasswordRequest();
        knownFp.setEmail("iso@example.com");
        assertThat(ownerService.forgotPassword(knownFp)).isEqualTo(OwnerService.GENERIC_FORGOT_PASSWORD_MESSAGE);
        assertThat(ownerService.forgotPassword(knownFp)).isEqualTo(OwnerService.GENERIC_FORGOT_PASSWORD_MESSAGE);

        ResetPasswordRequest validReset = new ResetPasswordRequest();
        validReset.setEmail("iso@example.com");
        validReset.setOtp(resetOtp.get());
        validReset.setNewPassword("RecoveredPass!2");
        assertThat(ownerService.resetPassword(validReset)).isEqualTo("Password reset successfully.");
        assertThat(ownerService.resetPassword(validReset)).isEqualTo(OwnerService.GENERIC_RESET_FAIL_MESSAGE);

        Owner afterReset = ownerRepository.findByEmailIgnoreCase("iso@example.com").orElseThrow();
        assertThat(afterReset.getTokenVersion()).isEqualTo(1L);
        assertThat(passwordEncoder.matches("RecoveredPass!2", afterReset.getPassword())).isTrue();
    }

    @Test
    void legacyExpiredSha256HashIsRejectedAndEmailChangeRejectsLegacyHash() throws Exception {
        String otp = "135790";
        String legacyHash = HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(otp.getBytes(StandardCharsets.UTF_8)));

        mongoTemplate.insert(new Document("name", "Expired Legacy")
                .append("email", "legacy-exp@example.com")
                .append("password", passwordEncoder.encode("LegacyPass!1"))
                .append("phone", "9876543210")
                .append("role", "OWNER")
                .append("emailVerified", false)
                .append("active", false)
                .append("registrationOtpHash", legacyHash)
                .append("registrationOtpExpiry", System.currentTimeMillis() - 10_000L), "owners");

        assertThat(ownerService.verifyOwnerRegistration(
                new OwnerRegisterVerifyRequest("legacy-exp@example.com", cryptoService.generateChallengeId(), otp, "LegacyPass!1")))
                .isEqualTo(OwnerService.GENERIC_VERIFY_REG_FAIL_MESSAGE);
        assertThat(ownerRepository.findByEmailIgnoreCase("legacy-exp@example.com").orElseThrow().isEmailVerified()).isFalse();

        mongoTemplate.insert(new Document("name", "Email Change Legacy")
                .append("email", "legacy-ec@example.com")
                .append("password", passwordEncoder.encode("LegacyPass!1"))
                .append("phone", "9876543210")
                .append("role", "OWNER")
                .append("emailVerified", true)
                .append("active", true)
                .append("pendingEmail", "legacy-ec-new@example.com")
                .append("emailChangeOtpHash", legacyHash)
                .append("emailChangeOtpExpiry", System.currentTimeMillis() + 300_000L), "owners");

        authenticate("legacy-ec@example.com");
        assertThat(ownerService.verifyEmailChange(new VerifyEmailChangeRequest(otp)))
                .isEqualTo(OwnerService.GENERIC_EMAIL_CHANGE_FAIL_MESSAGE);
        assertThat(ownerRepository.findByEmailIgnoreCase("legacy-ec@example.com")).isPresent();
        assertThat(ownerRepository.findByEmailIgnoreCase("legacy-ec-new@example.com")).isEmpty();
    }

    @Test
    void emailChangeFlowEnforcesPasswordRateLimitKeepsCurrentEmailActiveAndPreventsDuplicateClaims() throws Exception {
        PendingReg r1 = registerAndCapture("Alice Host", "owner1@example.com", "9876543210", "OwnerOne!123");
        ownerService.verifyOwnerRegistrationResult(new OwnerRegisterVerifyRequest("owner1@example.com", r1.challengeId(), r1.otp(), "OwnerOne!123"));
        PendingReg r2 = registerAndCapture("Bob Host", "owner2@example.com", "9876543210", "OwnerTwo!123");
        ownerService.verifyOwnerRegistrationResult(new OwnerRegisterVerifyRequest("owner2@example.com", r2.challengeId(), r2.otp(), "OwnerTwo!123"));

        authenticate("owner1@example.com");
        UpdateOwnerProfileRequest normalUpdate = new UpdateOwnerProfileRequest();
        normalUpdate.setName("Alice Updated");
        normalUpdate.setEmail("owner1@example.com");
        normalUpdate.setPhone("9876543211");
        normalUpdate.setWhatsappNumber("9876543211");
        assertThat(ownerService.updateMyProfile(normalUpdate)).isEqualTo("Profile updated successfully");
        Owner o1AfterNormal = ownerRepository.findByEmailIgnoreCase("owner1@example.com").orElseThrow();
        assertThat(o1AfterNormal.getName()).isEqualTo("Alice Updated");
        assertThat(o1AfterNormal.getTokenVersion()).isZero();

        UpdateOwnerProfileRequest missingPw = new UpdateOwnerProfileRequest();
        missingPw.setName("Alice Updated");
        missingPw.setEmail("claimed@example.com");
        missingPw.setPhone("9876543211");
        missingPw.setWhatsappNumber("9876543211");
        assertThatThrownBy(() -> ownerService.updateMyProfile(missingPw)).isInstanceOf(IllegalArgumentException.class);

        missingPw.setCurrentPassword("WrongPass!99");
        for (int i = 0; i < 5; i++) {
            assertThatThrownBy(() -> ownerService.updateMyProfile(missingPw)).isInstanceOf(BadCredentialsException.class);
        }
        assertThatThrownBy(() -> ownerService.updateMyProfile(missingPw)).isInstanceOf(RateLimitExceededException.class);

        Owner o1 = ownerRepository.findByEmailIgnoreCase("owner1@example.com").orElseThrow();
        rateLimitService.resetEmailChangePasswordCheck(o1.getId());

        AtomicReference<String> ecOtp1 = new AtomicReference<>();
        doAnswer(inv -> {
            ecOtp1.set(inv.getArgument(1));
            return null;
        }).when(emailService).sendRegistrationOtpEmail(eq("claimed@example.com"), anyString());
        missingPw.setCurrentPassword("OwnerOne!123");
        ownerService.updateMyProfile(missingPw);

        Owner o1Pending = ownerRepository.findByEmailIgnoreCase("owner1@example.com").orElseThrow();
        assertThat(o1Pending.isEmailVerified()).isTrue();
        assertThat(o1Pending.isActive()).isTrue();
        assertThat(o1Pending.getTokenVersion()).isZero();
        assertThat(o1Pending.getPendingEmail()).isEqualTo("claimed@example.com");

        assertThat(ownerService.verifyEmailChange(new VerifyEmailChangeRequest(wrongOtp(ecOtp1.get()))))
                .isEqualTo(OwnerService.GENERIC_EMAIL_CHANGE_FAIL_MESSAGE);
        assertThat(ownerRepository.findByEmailIgnoreCase("owner1@example.com").orElseThrow().getEmailChangeOtpAttempts())
                .isEqualTo(1);

        String ecBucketId = cryptoService.computeRateLimitId(OtpPurpose.EMAIL_CHANGE, "claimed@example.com");
        mongoTemplate.getCollection(OtpRateLimitService.COLLECTION_NAME).updateOne(
                new Document("_id", ecBucketId),
                new Document("$set", new Document("lastSentAt", System.currentTimeMillis() - 120_000L)));
        authenticate("owner2@example.com");
        AtomicReference<String> ecOtp2 = new AtomicReference<>();
        doAnswer(inv -> {
            ecOtp2.set(inv.getArgument(1));
            return null;
        }).when(emailService).sendRegistrationOtpEmail(eq("claimed@example.com"), anyString());
        UpdateOwnerProfileRequest o2Req = new UpdateOwnerProfileRequest();
        o2Req.setName("Owner Two");
        o2Req.setEmail("claimed@example.com");
        o2Req.setPhone("9876543210");
        o2Req.setWhatsappNumber("9876543210");
        o2Req.setCurrentPassword("OwnerTwo!123");
        ownerService.updateMyProfile(o2Req);

        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger wins = new AtomicInteger();
        AtomicInteger conflicts = new AtomicInteger();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> f1 = pool.submit(() -> {
                authenticate("owner1@example.com");
                try {
                    start.await();
                    if (OwnerService.EMAIL_CHANGE_VERIFIED_MESSAGE.equals(
                            ownerService.verifyEmailChange(new VerifyEmailChangeRequest(ecOtp1.get())))) {
                        wins.incrementAndGet();
                    }
                } catch (ConflictException ex) {
                    conflicts.incrementAndGet();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    SecurityContextHolder.clearContext();
                }
            });
            Future<?> f2 = pool.submit(() -> {
                authenticate("owner2@example.com");
                try {
                    start.await();
                    if (OwnerService.EMAIL_CHANGE_VERIFIED_MESSAGE.equals(
                            ownerService.verifyEmailChange(new VerifyEmailChangeRequest(ecOtp2.get())))) {
                        wins.incrementAndGet();
                    }
                } catch (ConflictException ex) {
                    conflicts.incrementAndGet();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    SecurityContextHolder.clearContext();
                }
            });
            start.countDown();
            f1.get();
            f2.get();
        } finally {
            pool.shutdownNow();
        }
        assertThat(wins.get()).isEqualTo(1);
        assertThat(conflicts.get()).isEqualTo(1);
        Owner winner = ownerRepository.findByEmailIgnoreCase("claimed@example.com").orElseThrow();
        assertThat(winner.getTokenVersion()).isEqualTo(1L);
        assertThat(winner.getPendingEmail()).isNull();
        assertThat(winner.getEmailChangeOtpHash()).isNull();
    }

    @Test
    void normalProfileUpdateLoginAndProfileImageDoNotOverwriteConcurrentSecurityState() throws Exception {
        PendingReg reg = registerAndCapture("Alice Host", "stale@example.com", "9876543210", "InitialPass!1");
        ownerService.verifyOwnerRegistrationResult(
                new OwnerRegisterVerifyRequest("stale@example.com", reg.challengeId(), reg.otp(), "InitialPass!1"));

        Owner seed = ownerRepository.findByEmailIgnoreCase("stale@example.com").orElseThrow();
        seed.setVerificationStatus(VerificationStatus.VERIFIED);
        seed.setVerificationDocumentType("AADHAAR");
        seed.setVerificationDocumentNumber("XXXX-XXXX-4321");
        seed.setPendingEmail("pending-new@example.com");
        seed.setEmailChangeOtpHash(cryptoService.createEncodedChallengeHash(
                OtpPurpose.EMAIL_CHANGE, seed.getId(), "pending-new@example.com", "111222"));
        seed.setEmailChangeOtpExpiry(System.currentTimeMillis() + 600_000L);
        seed.setResetOtpHash(cryptoService.createEncodedChallengeHash(
                OtpPurpose.PASSWORD_RESET, seed.getId(), "stale@example.com", "333444"));
        seed.setResetOtpExpiry(System.currentTimeMillis() + 600_000L);
        seed.setTokenVersion(3L);
        ownerRepository.save(seed);

        CountDownLatch snapshotRead = new CountDownLatch(1);
        CountDownLatch resetCommitted = new CountDownLatch(1);
        OwnerRepository interceptRepo = interceptFirstFindByEmail("stale@example.com", () -> {
            snapshotRead.countDown();
            try {
                assertThat(resetCommitted.await(5, TimeUnit.SECONDS)).isTrue();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new RuntimeException(e);
            }
        });
        OwnerService staleProfileService = new OwnerService(
                interceptRepo, adminRepository, mock(JwtService.class), mock(CloudinaryService.class),
                emailService, passwordEncoder, mongoTemplate, cryptoService, rateLimitService, transactionManager);

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<String> profileFuture = pool.submit(() -> {
                authenticate("stale@example.com");
                try {
                    UpdateOwnerProfileRequest req = new UpdateOwnerProfileRequest();
                    req.setName("Fresh Name");
                    req.setEmail("stale@example.com");
                    req.setPhone("9876543299");
                    req.setWhatsappNumber("9876543299");
                    return staleProfileService.updateMyProfile(req);
                } finally {
                    SecurityContextHolder.clearContext();
                }
            });
            assertThat(snapshotRead.await(5, TimeUnit.SECONDS)).isTrue();
            ResetPasswordRequest resetReq = new ResetPasswordRequest();
            resetReq.setEmail("stale@example.com");
            resetReq.setOtp("333444");
            resetReq.setNewPassword("UpdatedPass!2");
            assertThat(ownerService.resetPassword(resetReq)).isEqualTo("Password reset successfully.");
            resetCommitted.countDown();
            assertThatThrownBy(() -> profileFuture.get(5, TimeUnit.SECONDS))
                    .hasCauseInstanceOf(ConflictException.class);
        } finally {
            pool.shutdownNow();
        }

        Owner afterStale = ownerRepository.findByEmailIgnoreCase("stale@example.com").orElseThrow();
        assertThat(afterStale.getName()).isEqualTo("Alice Host");
        assertThat(afterStale.getPhone()).isEqualTo("9876543210");
        assertThat(passwordEncoder.matches("UpdatedPass!2", afterStale.getPassword())).isTrue();
        assertThat(afterStale.getTokenVersion()).isEqualTo(4L);
        assertThat(afterStale.getPendingEmail()).isNull();
        assertThat(afterStale.getResetOtpHash()).isNull();
        assertThat(afterStale.getVerificationStatus()).isEqualTo(VerificationStatus.VERIFIED);

        authenticate("stale@example.com");
        try {
            UpdateOwnerProfileRequest freshReq = new UpdateOwnerProfileRequest();
            freshReq.setName("Fresh Name");
            freshReq.setEmail("stale@example.com");
            freshReq.setPhone("9876543299");
            freshReq.setWhatsappNumber("9876543299");
            assertThat(ownerService.updateMyProfile(freshReq)).isEqualTo("Profile updated successfully");
        } finally {
            SecurityContextHolder.clearContext();
        }

        PasswordEncoder pausingEncoder = mock(PasswordEncoder.class);
        CountDownLatch inBcrypt = new CountDownLatch(1);
        CountDownLatch pwChanged = new CountDownLatch(1);
        when(pausingEncoder.matches(eq("UpdatedPass!2"), anyString())).thenAnswer(inv -> {
            inBcrypt.countDown();
            assertThat(pwChanged.await(5, TimeUnit.SECONDS)).isTrue();
            return true;
        });
        JwtService jwtMock = mock(JwtService.class);
        when(jwtMock.generateToken(anyString(), any(Long.class))).thenReturn("jwt-token");
        AuthService authService = new AuthService(adminRepository, ownerRepository, pausingEncoder, jwtMock, mongoTemplate);

        ExecutorService loginPool = Executors.newSingleThreadExecutor();
        try {
            LoginRequest staleLoginReq = new LoginRequest();
            staleLoginReq.setEmail("stale@example.com");
            staleLoginReq.setPassword("UpdatedPass!2");
            Future<?> loginFuture = loginPool.submit(() -> authService.login(staleLoginReq));
            assertThat(inBcrypt.await(5, TimeUnit.SECONDS)).isTrue();

            authenticate("stale@example.com");
            ChangePasswordRequest cpReq = new ChangePasswordRequest();
            cpReq.setOldPassword("UpdatedPass!2");
            cpReq.setNewPassword("NewestPass!3");
            assertThat(ownerService.changePassword(cpReq)).isEqualTo("Password changed successfully");
            pwChanged.countDown();

            assertThatThrownBy(() -> loginFuture.get(5, TimeUnit.SECONDS))
                    .hasCauseInstanceOf(BadCredentialsException.class);
            verify(jwtMock, never()).generateToken(anyString(), any(Long.class));
        } finally {
            SecurityContextHolder.clearContext();
            loginPool.shutdownNow();
        }

        Owner afterLogin = ownerRepository.findByEmailIgnoreCase("stale@example.com").orElseThrow();
        assertThat(passwordEncoder.matches("NewestPass!3", afterLogin.getPassword())).isTrue();
        assertThat(afterLogin.getTokenVersion()).isEqualTo(5L);

        BufferedImage img = new BufferedImage(10, 10, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(Color.GREEN);
        g.fillRect(0, 0, 10, 10);
        g.dispose();
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        ImageIO.write(img, "png", baos);
        MockMultipartFile validPng = new MockMultipartFile("image", "avatar.png", "image/png", baos.toByteArray());

        CloudinaryService cloud = mock(CloudinaryService.class);
        when(cloud.uploadProfileImage(any())).thenReturn(Map.of(
                "url", "https://res.cloudinary.com/demo/image/upload/studentpg/profiles/avatar1.png",
                "publicId", "studentpg/profiles/avatar1"
        ));
        OwnerService mediaService = new OwnerService(
                ownerRepository, adminRepository, jwtMock, cloud, emailService, passwordEncoder,
                mongoTemplate, cryptoService, rateLimitService, transactionManager);
        authenticate("stale@example.com");
        assertThat(mediaService.uploadProfileImage(validPng)).isEqualTo("Profile image uploaded successfully.");
        assertThat(mediaService.deleteProfileImage()).isEqualTo("Profile image deleted successfully.");
        verify(cloud).deleteImage("studentpg/profiles/avatar1");

        PGRepository pgRepo = mock(PGRepository.class);
        UnassignedImageUploadRepository uploadRepo = mock(UnassignedImageUploadRepository.class);
        when(pgRepo.save(any(PG.class))).thenAnswer(inv -> inv.getArgument(0));
        List<PGImage> images = List.of(
                new PGImage("studentpg/1", "https://res.cloudinary.com/demo/image/upload/v1/studentpg/1.jpg"),
                new PGImage("studentpg/2", "https://res.cloudinary.com/demo/image/upload/v1/studentpg/2.jpg"),
                new PGImage("studentpg/3", "https://res.cloudinary.com/demo/image/upload/v1/studentpg/3.jpg")
        );
        when(cloud.getCloudName()).thenReturn("demo");
        for (PGImage im : images) {
            UnassignedImageUpload u = new UnassignedImageUpload(
                    im.getPublicId(), afterLogin.getId(), Instant.now(), im.getUrl(), "jpg", "image");
            when(uploadRepo.findByPublicId(im.getPublicId())).thenReturn(Optional.of(u));
            when(uploadRepo.deleteByPublicIdAndOwnerId(im.getPublicId(), afterLogin.getId())).thenReturn(1L);
        }
        PGService pgService = new PGService(pgRepo, ownerRepository, cloud, uploadRepo, mongoTemplate);
        PG pg = new PG();
        pg.setPgName("Safe PG");
        pg.setCity("Bhopal");
        pg.setState("MP");
        pg.setAddress("MP Nagar");
        pg.setPincode("462011");
        pg.setRent(new java.math.BigDecimal("7500"));
        pg.setContactPhone("9876543288");
        pg.setConfirmContactPhone("9876543288");
        pg.setAadhaarNumber("999988887777");
        pg.setImages(images);
        pgService.addPG(pg);

        Owner afterPg = ownerRepository.findByEmailIgnoreCase("stale@example.com").orElseThrow();
        assertThat(afterPg.getPhone()).isEqualTo("9876543288");
        assertThat(afterPg.getVerificationStatus()).isEqualTo(VerificationStatus.VERIFIED);
        assertThat(afterPg.getVerificationDocumentNumber()).isEqualTo("XXXX-XXXX-4321");
        assertThat(afterPg.getTokenVersion()).isEqualTo(5L);
    }

    @Test
    void resetPasswordAndEmailChangeCrossInvalidateStaleChallenges() {
        PendingReg reg = registerAndCapture("Cross Owner", "cross@example.com", "9876543210", "CrossPass!1");
        ownerService.verifyOwnerRegistrationResult(
                new OwnerRegisterVerifyRequest("cross@example.com", reg.challengeId(), reg.otp(), "CrossPass!1"));

        authenticate("cross@example.com");
        AtomicReference<String> ecOtp = new AtomicReference<>();
        doAnswer(inv -> {
            ecOtp.set(inv.getArgument(1));
            return null;
        }).when(emailService).sendRegistrationOtpEmail(eq("attacker-pending@example.com"), anyString());
        UpdateOwnerProfileRequest ecReq = new UpdateOwnerProfileRequest();
        ecReq.setName("Cross Owner");
        ecReq.setEmail("attacker-pending@example.com");
        ecReq.setPhone("9876543210");
        ecReq.setWhatsappNumber("9876543210");
        ecReq.setCurrentPassword("CrossPass!1");
        ownerService.updateMyProfile(ecReq);

        AtomicReference<String> resetOtp = new AtomicReference<>();
        doAnswer(inv -> {
            resetOtp.set(inv.getArgument(1));
            return null;
        }).when(emailService).sendOtpEmail(eq("cross@example.com"), anyString());
        ForgotPasswordRequest fp = new ForgotPasswordRequest();
        fp.setEmail("cross@example.com");
        ownerService.forgotPassword(fp);

        ResetPasswordRequest rp = new ResetPasswordRequest();
        rp.setEmail("cross@example.com");
        rp.setOtp(resetOtp.get());
        rp.setNewPassword("CrossPass!2");
        assertThat(ownerService.resetPassword(rp)).isEqualTo("Password reset successfully.");

        Owner afterReset = ownerRepository.findByEmailIgnoreCase("cross@example.com").orElseThrow();
        assertThat(afterReset.getPendingEmail()).isNull();
        assertThat(afterReset.getEmailChangeOtpHash()).isNull();
        assertThat(afterReset.getTokenVersion()).isEqualTo(1L);
        assertThat(ownerService.verifyEmailChange(new VerifyEmailChangeRequest(ecOtp.get())))
                .isEqualTo(OwnerService.GENERIC_EMAIL_CHANGE_FAIL_MESSAGE);

        String fpBucket = cryptoService.computeRateLimitId(OtpPurpose.PASSWORD_RESET, "cross@example.com");
        mongoTemplate.getCollection(OtpRateLimitService.COLLECTION_NAME).updateOne(
                new Document("_id", fpBucket),
                new Document("$set", new Document("lastSentAt", System.currentTimeMillis() - 120_000L)));
        AtomicReference<String> staleResetOtp = new AtomicReference<>();
        doAnswer(inv -> {
            staleResetOtp.set(inv.getArgument(1));
            return null;
        }).when(emailService).sendOtpEmail(eq("cross@example.com"), anyString());
        ownerService.forgotPassword(fp);

        AtomicReference<String> validEcOtp = new AtomicReference<>();
        doAnswer(inv -> {
            validEcOtp.set(inv.getArgument(1));
            return null;
        }).when(emailService).sendRegistrationOtpEmail(eq("cross-new@example.com"), anyString());
        ecReq.setEmail("cross-new@example.com");
        ecReq.setCurrentPassword("CrossPass!2");
        ownerService.updateMyProfile(ecReq);
        assertThat(ownerService.verifyEmailChange(new VerifyEmailChangeRequest(validEcOtp.get())))
                .isEqualTo(OwnerService.EMAIL_CHANGE_VERIFIED_MESSAGE);

        Owner afterEmailSwap = ownerRepository.findByEmailIgnoreCase("cross-new@example.com").orElseThrow();
        assertThat(afterEmailSwap.getResetOtpHash()).isNull();
        assertThat(afterEmailSwap.getTokenVersion()).isEqualTo(2L);

        ResetPasswordRequest staleReset = new ResetPasswordRequest();
        staleReset.setEmail("cross-new@example.com");
        staleReset.setOtp(staleResetOtp.get());
        staleReset.setNewPassword("HijackPass!9");
        assertThat(ownerService.resetPassword(staleReset)).isEqualTo(OwnerService.GENERIC_RESET_FAIL_MESSAGE);
    }

    @Test
    void concurrentResendAndVerifyCannotRestoreConsumedChallenge() throws Exception {
        PendingReg reg = registerAndCapture("Race Verify", "raceverify@example.com", "9876543210", "RacePass!1");
        ageRegistrationCooldown("raceverify@example.com");

        // Order A: verify consumes pending_registrations row first, then resend sees nothing -> sends zero email.
        CountDownLatch start = new CountDownLatch(1);
        reset(emailService);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<OwnerService.VerificationResult> verifyFuture = pool.submit(() -> {
                start.await();
                return ownerService.verifyOwnerRegistrationResult(
                        new OwnerRegisterVerifyRequest("raceverify@example.com", reg.challengeId(), reg.otp(), "RacePass!1"));
            });
            // Ensure verify completes before resend runs deterministically.
            start.countDown();
            assertThat(verifyFuture.get(5, TimeUnit.SECONDS).success()).isTrue();
            assertThat(ownerService.resendRegistrationOtp(
                    new ResendRegistrationOtpRequest("raceverify@example.com", reg.challengeId())))
                    .isEqualTo(OwnerService.GENERIC_RESEND_MESSAGE);
        } finally {
            pool.shutdownNow();
        }
        verify(emailService, never()).sendRegistrationOtpEmail(anyString(), anyString(), any());
        assertThat(mongoTemplate.findById(reg.challengeId(), PendingRegistration.class)).isNull();
        assertThat(ownerRepository.findByEmailIgnoreCase("raceverify@example.com").orElseThrow().isEmailVerified()).isTrue();
    }

    @Test
    void emailChangeInitiationRejectsStaleAuthorizationAfterPasswordResetChangeOrDeactivation() throws Exception {
        PendingReg reg = registerAndCapture("Race Owner", "auth-race@example.com", "9876543210", "RaceInit!1");
        ownerService.verifyOwnerRegistrationResult(
                new OwnerRegisterVerifyRequest("auth-race@example.com", reg.challengeId(), reg.otp(), "RaceInit!1"));

        AtomicReference<String> resetOtp = new AtomicReference<>();
        doAnswer(inv -> {
            resetOtp.set(inv.getArgument(1));
            return null;
        }).when(emailService).sendOtpEmail(eq("auth-race@example.com"), anyString());
        ForgotPasswordRequest fp = new ForgotPasswordRequest();
        fp.setEmail("auth-race@example.com");
        ownerService.forgotPassword(fp);

        runStaleEmailChangeRace("auth-race@example.com", "RaceInit!1", "attacker-reset@example.com", () -> {
            ResetPasswordRequest rp = new ResetPasswordRequest();
            rp.setEmail("auth-race@example.com");
            rp.setOtp(resetOtp.get());
            rp.setNewPassword("RaceInit!2");
            assertThat(ownerService.resetPassword(rp)).isEqualTo("Password reset successfully.");
        });

        runStaleEmailChangeRace("auth-race@example.com", "RaceInit!2", "attacker-change@example.com", () -> {
            authenticate("auth-race@example.com");
            try {
                ChangePasswordRequest cp = new ChangePasswordRequest();
                cp.setOldPassword("RaceInit!2");
                cp.setNewPassword("RaceInit!3");
                assertThat(ownerService.changePassword(cp)).isEqualTo("Password changed successfully");
            } finally {
                SecurityContextHolder.clearContext();
            }
        });

        runStaleEmailChangeRace("auth-race@example.com", "RaceInit!3", "attacker-revoke@example.com", () ->
                mongoTemplate.updateFirst(
                        Query.query(Criteria.where("email").is("auth-race@example.com")),
                        new Update().inc("tokenVersion", 1L),
                        Owner.class));

        runStaleEmailChangeRace("auth-race@example.com", "RaceInit!3", "attacker-deact@example.com", () ->
                mongoTemplate.updateFirst(
                        Query.query(Criteria.where("email").is("auth-race@example.com")),
                        new Update().set("active", false),
                        Owner.class));

        Owner finalOwner = ownerRepository.findByEmailIgnoreCase("auth-race@example.com").orElseThrow();
        assertThat(finalOwner.getPendingEmail()).isNull();
        assertThat(finalOwner.getEmailChangeOtpHash()).isNull();
        assertThat(finalOwner.isActive()).isFalse();
        assertThat(finalOwner.getTokenVersion()).isEqualTo(3L);
    }

    private void runStaleEmailChangeRace(String ownerEmail, String oldPassword, String targetNewEmail, Runnable concurrentAction)
            throws Exception {
        CountDownLatch inBcrypt = new CountDownLatch(1);
        CountDownLatch actionDone = new CountDownLatch(1);
        PasswordEncoder pausingEncoder = mock(PasswordEncoder.class);
        when(pausingEncoder.matches(eq(oldPassword), anyString())).thenAnswer(inv -> {
            inBcrypt.countDown();
            assertThat(actionDone.await(5, TimeUnit.SECONDS)).isTrue();
            return true;
        });
        reset(emailService);
        OwnerService racingService = new OwnerService(
                ownerRepository, adminRepository, mock(JwtService.class), mock(CloudinaryService.class),
                emailService, pausingEncoder, mongoTemplate, cryptoService, rateLimitService, transactionManager);

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<?> future = pool.submit(() -> {
                authenticate(ownerEmail);
                try {
                    UpdateOwnerProfileRequest req = new UpdateOwnerProfileRequest();
                    req.setName("Race Owner");
                    req.setEmail(targetNewEmail);
                    req.setPhone("9876543210");
                    req.setWhatsappNumber("9876543210");
                    req.setCurrentPassword(oldPassword);
                    racingService.updateMyProfile(req);
                } finally {
                    SecurityContextHolder.clearContext();
                }
            });
            assertThat(inBcrypt.await(5, TimeUnit.SECONDS)).isTrue();
            concurrentAction.run();
            actionDone.countDown();
            assertThatThrownBy(() -> future.get(5, TimeUnit.SECONDS))
                    .hasCauseInstanceOf(ConflictException.class);
            verify(emailService, never()).sendRegistrationOtpEmail(eq(targetNewEmail), anyString());
        } finally {
            pool.shutdownNow();
        }
    }
}
