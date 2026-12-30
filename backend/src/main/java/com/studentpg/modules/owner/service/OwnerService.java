package com.studentpg.modules.owner.service;

import com.studentpg.common.exception.ConflictException;
import com.studentpg.common.exception.RateLimitExceededException;
import com.studentpg.common.exception.ServiceUnavailableException;
import com.studentpg.infrastructure.cloudinary.CloudinaryService;
import com.studentpg.infrastructure.email.EmailService;
import com.studentpg.modules.owner.dto.request.ChangePasswordRequest;
import com.studentpg.modules.owner.dto.request.ForgotPasswordRequest;
import com.studentpg.modules.owner.dto.request.OwnerRegisterRequest;
import com.studentpg.modules.owner.dto.request.OwnerRegisterVerifyRequest;
import com.studentpg.modules.owner.dto.request.ResendRegistrationOtpRequest;
import com.studentpg.modules.owner.dto.request.ResetPasswordRequest;
import com.studentpg.modules.owner.dto.request.UpdateOwnerProfileRequest;
import com.studentpg.modules.owner.dto.request.VerifyEmailChangeRequest;
import com.studentpg.modules.owner.dto.response.OwnerProfileResponse;
import com.studentpg.modules.owner.entity.Owner;
import com.studentpg.modules.owner.entity.PendingRegistration;
import com.studentpg.modules.admin.repository.AdminRepository;
import com.studentpg.modules.owner.entity.VerificationStatus;
import com.studentpg.modules.owner.dto.request.OwnerVerificationRequest;
import com.studentpg.modules.owner.repository.OwnerRepository;
import com.studentpg.security.jwt.JwtService;
import com.mongodb.MongoException;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.FindOneAndUpdateOptions;
import com.mongodb.client.model.ReturnDocument;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.io.IOException;
import java.util.Collections;
import java.util.Date;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import java.util.regex.Pattern;
import java.time.Instant;

 

@Service
public class OwnerService {
         

    private static final Logger logger =
            LoggerFactory.getLogger(OwnerService.class);

    private static final int MAX_OTP_ATTEMPTS = 5;
    private static final long OTP_VALID_MILLIS = 10 * 60 * 1000L;
    private static final long PENDING_REGISTRATION_TTL_MILLIS = 24L * 60L * 60L * 1000L;
    // Bounded for ~10-way concurrent bursts on a single PendingRegistration document:
    // up to 8 retries (9 attempts) with equal-jitter exponential backoff (15ms..250ms)
    // capped by a 2000ms total retry wall-clock budget.
    static final int MAX_TX_TRANSIENT_RETRIES = 8;
    static final long TX_RETRY_BASE_BACKOFF_MS = 15L;
    static final long TX_RETRY_MAX_BACKOFF_MS = 250L;
    static final long MAX_TX_RETRY_DURATION_MS = 2000L;
    static final String REGISTRATION_TEMP_UNAVAILABLE_MESSAGE =
            "Unable to complete registration right now. Please try again.";
    static final String REGISTRATION_AMBIGUOUS_COMMIT_MESSAGE =
            "Unable to confirm registration right now. Please try logging in or registering again.";
    private static final long MAX_VERIFICATION_DOCUMENT_BYTES = 5L * 1024 * 1024;

    public record RegistrationResult(String message, String challengeId) {}
    public record VerificationResult(boolean success, String message, Owner createdOwner) {}

    private static final class RegistrationAbortException extends RuntimeException {
        RegistrationAbortException(String reason) {
            super(reason);
        }
    }

    public static final String GENERIC_REGISTER_MESSAGE =
            "If this email is eligible, a verification code has been sent.";
    public static final String GENERIC_RESEND_MESSAGE =
            "If an unverified account exists with this email, a new verification code has been sent.";
    public static final String GENERIC_FORGOT_PASSWORD_MESSAGE =
            "If an account exists with this email, a reset code has been sent.";
    public static final String GENERIC_VERIFY_REG_FAIL_MESSAGE =
            "Invalid or expired verification code.";
    public static final String GENERIC_RESET_FAIL_MESSAGE =
            "Invalid or expired reset code.";
    public static final String EMAIL_CHANGE_VERIFIED_MESSAGE =
            "Email address updated and verified successfully. Please log in again.";
    public static final String GENERIC_EMAIL_CHANGE_FAIL_MESSAGE =
            "Invalid or expired verification code.";

    private final OwnerRepository ownerRepository;
    private final AdminRepository adminRepository;
    private final JwtService jwtService;
    private final CloudinaryService cloudinaryService;
    private final EmailService emailService;

    private final PasswordEncoder passwordEncoder;
    private final MongoTemplate mongoTemplate;
    private final OtpCryptoService otpCryptoService;
    private final OtpRateLimitService otpRateLimitService;
    private final PlatformTransactionManager transactionManager;

    @Autowired
    public OwnerService(
            OwnerRepository ownerRepository,
            AdminRepository adminRepository,
            JwtService jwtService,
            CloudinaryService cloudinaryService,
            EmailService emailService,
            PasswordEncoder passwordEncoder,
            @Autowired(required = false) MongoTemplate mongoTemplate,
            OtpCryptoService otpCryptoService,
            OtpRateLimitService otpRateLimitService,
            @Autowired(required = false) PlatformTransactionManager transactionManager
    ) {
        this.ownerRepository = ownerRepository;
        this.adminRepository = adminRepository;
        this.jwtService = jwtService;
        this.cloudinaryService = cloudinaryService;
        this.emailService = emailService;
        this.passwordEncoder = passwordEncoder;
        this.mongoTemplate = mongoTemplate;
        this.otpCryptoService = otpCryptoService;
        this.otpRateLimitService = otpRateLimitService;
        this.transactionManager = transactionManager;
    }

    public OwnerService(
            OwnerRepository ownerRepository,
            AdminRepository adminRepository,
            JwtService jwtService,
            CloudinaryService cloudinaryService,
            EmailService emailService,
            PasswordEncoder passwordEncoder,
            MongoTemplate mongoTemplate,
            OtpCryptoService otpCryptoService,
            OtpRateLimitService otpRateLimitService
    ) {
        this(ownerRepository, adminRepository, jwtService, cloudinaryService, emailService, passwordEncoder,
                mongoTemplate, otpCryptoService, otpRateLimitService, null);
    }

    public OwnerService(
            OwnerRepository ownerRepository,
            AdminRepository adminRepository,
            JwtService jwtService,
            CloudinaryService cloudinaryService,
            EmailService emailService,
            PasswordEncoder passwordEncoder,
            MongoTemplate mongoTemplate
    ) {
        this(ownerRepository, adminRepository, jwtService, cloudinaryService, emailService, passwordEncoder,
                mongoTemplate, null, null, null);
    }

    public OwnerService(
            OwnerRepository ownerRepository,
            AdminRepository adminRepository,
            JwtService jwtService,
            CloudinaryService cloudinaryService,
            EmailService emailService,
            PasswordEncoder passwordEncoder
    ) {
        this(ownerRepository, adminRepository, jwtService, cloudinaryService, emailService, passwordEncoder,
                null, null, null, null);
    }

    // =========================================================
    // GET LOGGED-IN OWNER
    // =========================================================

    private Owner getLoggedInOwner() {

        Authentication authentication =
                SecurityContextHolder
                        .getContext()
                        .getAuthentication();

        if (authentication == null
                || !authentication.isAuthenticated()
                || authentication.getName() == null
                || authentication.getName().isBlank()) {

            throw new IllegalStateException(
                    "User is not authenticated"
            );
        }

        String email =
                normalizeEmail(authentication.getName());

        Owner owner =
                ownerRepository.findByEmailIgnoreCase(email)
                        .orElse(null);

        if (owner == null) {
            throw new IllegalStateException(
                    "Authenticated owner not found"
            );
        }

        return owner;
    }

    // =========================================================
    // REGISTER OWNER
    // =========================================================
  
    private void validatePassword(String password) {

    if (password == null || password.length() < 8) {

        throw new IllegalArgumentException(
                "Password must be at least 8 characters."
        );
    }
}

   public String registerOwner(OwnerRegisterRequest request) {
       return registerOwnerWithChallenge(request).message();
   }

   /**
    * Stores new unverified registration attempts strictly inside {@code pending_registrations}
    * (never in {@code owners}) so independent attempts cannot overwrite or activate each other.
    * Always returns a random opaque challengeId alongside the generic message for anti-enumeration.
    */
   public RegistrationResult registerOwnerWithChallenge(OwnerRegisterRequest request) {
       String email = normalizeEmail(request.getEmail());
       validatePassword(request.getPassword());
       requireOtpInfrastructure();

       String challengeId = otpCryptoService.generateChallengeId();

       // Never overwrite, duplicate, or activate existing admins, verified owners,
       // suspended/disabled owners, or legacy unverified owner records.
       if (adminRepository.existsByEmailIgnoreCase(email) || ownerRepository.existsByEmailIgnoreCase(email)) {
           return new RegistrationResult(GENERIC_REGISTER_MESSAGE, challengeId);
       }

       long now = System.currentTimeMillis();
       OtpRateLimitService.ReservationResult reservation =
               otpRateLimitService.reserveOtpIssuance(OtpPurpose.REGISTRATION, email, now);
       if (reservation.status() == OtpRateLimitService.Status.UNAVAILABLE) {
           throw new IllegalStateException("Unable to process verification request right now. Please try again in a moment.");
       }
       if (!reservation.isAllowed()) {
           return new RegistrationResult(GENERIC_REGISTER_MESSAGE, challengeId);
       }

       String trimmedName = request.getName().trim();
       String trimmedPhone = request.getPhone() != null && !request.getPhone().isBlank()
               ? request.getPhone().trim() : null;
       String trimmedWhatsapp = request.getWhatsappNumber() != null && !request.getWhatsappNumber().isBlank()
               ? request.getWhatsappNumber().trim() : null;

       String otp = otpCryptoService.generateOtp();
       String otpHash = otpCryptoService.createEncodedChallengeHash(
               OtpPurpose.REGISTRATION, challengeId, email, otp);

       if (!sendOtpEmailSafely("registration", () -> emailService.sendRegistrationOtpEmail(email, otp, trimmedName))) {
           // Preserve uniform 201 anti-enumeration response and keep quota consumed.
           return new RegistrationResult(GENERIC_REGISTER_MESSAGE, challengeId);
       }

       PendingRegistration pending = new PendingRegistration();
       pending.setId(challengeId);
       pending.setEmail(email);
       pending.setName(trimmedName);
       pending.setPhone(trimmedPhone);
       pending.setWhatsappNumber(trimmedWhatsapp);
       pending.setPasswordHash(passwordEncoder.encode(request.getPassword()));
       pending.setOtpHash(otpHash);
       pending.setOtpExpiry(now + OTP_VALID_MILLIS);
       pending.setOtpAttempts(0);
       pending.setCreatedAt(Instant.ofEpochMilli(now));
       pending.setExpiresAt(Instant.ofEpochMilli(now + PENDING_REGISTRATION_TTL_MILLIS));

       try {
           mongoTemplate.insert(pending);
       } catch (DuplicateKeyException ex) {
           return new RegistrationResult(GENERIC_REGISTER_MESSAGE, challengeId);
       }

       return new RegistrationResult(GENERIC_REGISTER_MESSAGE, challengeId);
   }

    /**
     * Resends an OTP strictly for the exact pending registration challenge while enforcing
     * the identity-wide rolling-hour quota and 60s cooldown. Never modifies profile/password
     * fields and never targets legacy {@code owners} records.
     */
    public String resendRegistrationOtp(ResendRegistrationOtpRequest request) {
        if (request == null || request.getEmail() == null || request.getEmail().isBlank()) {
            throw new IllegalArgumentException("Email is required");
        }
        String email = normalizeEmail(request.getEmail());
        String challengeId = request.getChallengeId() == null ? "" : request.getChallengeId().trim();
        requireOtpInfrastructure();
        if (!otpCryptoService.isValidChallengeId(challengeId)) {
            throw new IllegalArgumentException("Invalid registration challenge ID");
        }

        if (adminRepository.existsByEmailIgnoreCase(email) || ownerRepository.existsByEmailIgnoreCase(email)) {
            return GENERIC_RESEND_MESSAGE;
        }

        long now = System.currentTimeMillis();
        PendingRegistration pending = mongoTemplate.findOne(
                Query.query(Criteria.where("_id").is(challengeId).and("email").is(email)),
                PendingRegistration.class
        );
        if (pending == null || pending.getExpiresAt() == null
                || now >= pending.getExpiresAt().toEpochMilli()) {
            return GENERIC_RESEND_MESSAGE;
        }

        OtpRateLimitService.ReservationResult reservation =
                otpRateLimitService.reserveOtpIssuance(OtpPurpose.REGISTRATION, email, now);
        if (reservation.status() == OtpRateLimitService.Status.UNAVAILABLE) {
            throw new IllegalStateException("Unable to process verification request right now. Please try again in a moment.");
        }
        if (!reservation.isAllowed()) {
            return GENERIC_RESEND_MESSAGE;
        }

        String otp = otpCryptoService.generateOtp();
        String otpHash = otpCryptoService.createEncodedChallengeHash(
                OtpPurpose.REGISTRATION, challengeId, email, otp);

        PendingRegistration updated = mongoTemplate.findAndModify(
                Query.query(new Criteria().andOperator(
                        Criteria.where("_id").is(challengeId),
                        Criteria.where("email").is(email),
                        Criteria.where("passwordHash").is(pending.getPasswordHash()),
                        Criteria.where("expiresAt").gt(Date.from(Instant.ofEpochMilli(now)))
                )),
                new Update()
                        .set("otpHash", otpHash)
                        .set("otpExpiry", now + OTP_VALID_MILLIS)
                        .set("otpAttempts", 0),
                FindAndModifyOptions.options().returnNew(true),
                PendingRegistration.class
        );
        if (updated == null) {
            return GENERIC_RESEND_MESSAGE;
        }

        sendOtpEmailSafely("registration-resend",
                () -> emailService.sendRegistrationOtpEmail(email, otp, updated.getName()));
        return GENERIC_RESEND_MESSAGE;
    }

    public String verifyOwnerRegistration(OwnerRegisterVerifyRequest request) {
        return verifyOwnerRegistrationResult(request).message();
    }

    /**
     * Atomically consumes the exact {@code pending_registrations} challenge and creates a
     * brand-new verified {@code Owner} inside a MongoDB replica-set transaction ONLY when both
     * the challenge-bound v2 HMAC OTP and the matching password succeed.
     * Legacy unverified {@code owners} records are NEVER activated by this endpoint.
     */
    public VerificationResult verifyOwnerRegistrationResult(OwnerRegisterVerifyRequest request) {
        if (request == null || request.getEmail() == null || request.getEmail().isBlank()) {
            return new VerificationResult(false, GENERIC_VERIFY_REG_FAIL_MESSAGE, null);
        }
        String email = normalizeEmail(request.getEmail());
        String challengeId = request.getChallengeId() == null ? "" : request.getChallengeId().trim();
        String otp = request.getOtp() == null ? "" : request.getOtp().trim();
        String rawPassword = request.getPassword();
        requireOtpInfrastructure();

        if (!otpCryptoService.isValidChallengeId(challengeId) || rawPassword == null || rawPassword.isBlank()) {
            return new VerificationResult(false, GENERIC_VERIFY_REG_FAIL_MESSAGE, null);
        }
        if (transactionManager == null) {
            throw new IllegalStateException("Registration transaction service is unavailable.");
        }

        PendingRegistration pending = mongoTemplate.findOne(
                Query.query(Criteria.where("_id").is(challengeId).and("email").is(email)),
                PendingRegistration.class
        );
        if (pending == null) {
            return new VerificationResult(false, GENERIC_VERIFY_REG_FAIL_MESSAGE, null);
        }

        String storedHash = pending.getOtpHash();
        if (storedHash == null || storedHash.isBlank()
                || !otpCryptoService.isEncodedV2ChallengeFormat(storedHash)) {
            return new VerificationResult(false, GENERIC_VERIFY_REG_FAIL_MESSAGE, null);
        }

        long now = System.currentTimeMillis();
        // Explicit expiry checks — never rely solely on MongoDB TTL cleanup.
        if (now > pending.getOtpExpiry()
                || pending.getExpiresAt() == null
                || now >= pending.getExpiresAt().toEpochMilli()) {
            atomicInvalidatePendingRegistration(challengeId, email, storedHash, 0);
            return new VerificationResult(false, GENERIC_VERIFY_REG_FAIL_MESSAGE, null);
        }

        if (pending.getOtpAttempts() >= MAX_OTP_ATTEMPTS) {
            atomicInvalidatePendingRegistration(challengeId, email, storedHash, MAX_OTP_ATTEMPTS);
            return new VerificationResult(false, GENERIC_VERIFY_REG_FAIL_MESSAGE, null);
        }

        boolean otpMatches = otpCryptoService.verifyEncodedV2Otp(
                OtpPurpose.REGISTRATION, challengeId, email, storedHash, otp);
        boolean passwordMatches = pending.getPasswordHash() != null
                && passwordEncoder.matches(rawPassword, pending.getPasswordHash());
        if (!otpMatches || !passwordMatches) {
            atomicRecordPendingRegistrationFailure(challengeId, email, storedHash, now);
            return new VerificationResult(false, GENERIC_VERIFY_REG_FAIL_MESSAGE, null);
        }

        if (adminRepository.existsByEmailIgnoreCase(email) || ownerRepository.existsByEmailIgnoreCase(email)) {
            atomicInvalidatePendingRegistration(challengeId, email, storedHash, pending.getOtpAttempts());
            return new VerificationResult(false, GENERIC_VERIFY_REG_FAIL_MESSAGE, null);
        }

        Owner created = executeAtomicRegistrationTransaction(pending, email, challengeId, storedHash, now);
        if (created == null) {
            return new VerificationResult(false, GENERIC_VERIFY_REG_FAIL_MESSAGE, null);
        }
        return new VerificationResult(true, "Email verified successfully. You can now log in.", created);
    }

    private Owner executeAtomicRegistrationTransaction(
            PendingRegistration pending,
            String email,
            String challengeId,
            String storedHash,
            long now
    ) {
        return executeAtomicRegistrationTransaction(
                pending,
                email,
                challengeId,
                storedHash,
                now,
                System::nanoTime,
                Thread::sleep
        );
    }

    @FunctionalInterface
    interface InterruptibleDelay {
        void sleepMillis(long millis) throws InterruptedException;
    }

    Owner executeAtomicRegistrationTransaction(
            PendingRegistration pending,
            String email,
            String challengeId,
            String storedHash,
            long now,
            LongSupplier nanoClock,
            InterruptibleDelay sleeper
    ) {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        Pattern exactEmailIgnoreCase = Pattern.compile("^" + Pattern.quote(email) + "$", Pattern.CASE_INSENSITIVE);
        long deadlineNanos = nanoClock.getAsLong() + TimeUnit.MILLISECONDS.toNanos(MAX_TX_RETRY_DURATION_MS);
        int attempt = 0;

        while (true) {
            if (Thread.currentThread().isInterrupted()) {
                Thread.currentThread().interrupt();
                logger.warn("Registration transaction interrupted before attempt {}", attempt + 1);
                throw new ServiceUnavailableException(REGISTRATION_TEMP_UNAVAILABLE_MESSAGE);
            }
            try {
                // Each attempt executes inside a brand-new MongoDB transaction and reads fresh DB state.
                return tx.execute(status -> {
                    Query consumeQuery = Query.query(new Criteria().andOperator(
                            Criteria.where("_id").is(challengeId),
                            Criteria.where("email").is(email),
                            Criteria.where("passwordHash").is(pending.getPasswordHash()),
                            Criteria.where("otpHash").is(storedHash),
                            Criteria.where("otpExpiry").gt(now),
                            Criteria.where("expiresAt").gt(Date.from(Instant.ofEpochMilli(now))),
                            activeAttemptsCriteria("otpAttempts")
                    ));
                    PendingRegistration consumed = mongoTemplate.findAndRemove(consumeQuery, PendingRegistration.class);
                    if (consumed == null) {
                        status.setRollbackOnly();
                        return null;
                    }

                    boolean emailTaken = mongoTemplate.exists(
                            Query.query(Criteria.where("email").regex(exactEmailIgnoreCase)), "admins")
                            || mongoTemplate.exists(
                            Query.query(Criteria.where("email").regex(exactEmailIgnoreCase)), "owners");
                    if (emailTaken) {
                        throw new RegistrationAbortException("email_already_exists");
                    }

                    Owner owner = new Owner();
                    owner.setId(new ObjectId().toHexString());
                    owner.setName(consumed.getName());
                    owner.setEmail(email);
                    owner.setPhone(consumed.getPhone());
                    owner.setWhatsappNumber(consumed.getWhatsappNumber());
                    owner.setPassword(consumed.getPasswordHash());
                    owner.setRole("OWNER");
                    owner.setActive(true);
                    owner.setEmailVerified(true);
                    owner.setTokenVersion(0L);

                    Owner inserted = mongoTemplate.insert(owner);
                    // Remove any other competing pending challenges for the verified email atomically.
                    mongoTemplate.remove(
                            Query.query(Criteria.where("email").is(email)),
                            PendingRegistration.class
                    );
                    return inserted;
                });
            } catch (RegistrationAbortException | DuplicateKeyException ex) {
                return null;
            } catch (RuntimeException ex) {
                // Check ambiguous commit outcome FIRST: never retry when commit status is unknown.
                if (hasMongoErrorLabel(ex, "UnknownTransactionCommitResult")) {
                    logger.error("Registration transaction commit outcome is ambiguous ({})",
                            ex.getClass().getSimpleName());
                    throw new ServiceUnavailableException(REGISTRATION_AMBIGUOUS_COMMIT_MESSAGE);
                }
                if (hasMongoErrorLabel(ex, "TransientTransactionError") && attempt < MAX_TX_TRANSIENT_RETRIES) {
                    long remainingMs = TimeUnit.NANOSECONDS.toMillis(deadlineNanos - nanoClock.getAsLong());
                    if (remainingMs <= 0L) {
                        logger.error("Registration transaction retry budget expired ({}, attempts={})",
                                ex.getClass().getSimpleName(), attempt + 1);
                        throw new ServiceUnavailableException(REGISTRATION_TEMP_UNAVAILABLE_MESSAGE);
                    }
                    long expBackoff = Math.min(
                            TX_RETRY_MAX_BACKOFF_MS,
                            TX_RETRY_BASE_BACKOFF_MS * (1L << Math.min(attempt, 10))
                    );
                    long half = Math.max(1L, expBackoff / 2L);
                    long jittered = half + ThreadLocalRandom.current().nextLong(half + 1L);
                    long delayMs = Math.min(jittered, remainingMs);
                    attempt++;
                    logger.warn("Retrying transient registration transaction error (attempt {}, backoffMs={})",
                            attempt, delayMs);
                    try {
                        sleeper.sleepMillis(delayMs);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        logger.warn("Registration transaction interrupted during retry backoff (attempt {})", attempt);
                        throw new ServiceUnavailableException(REGISTRATION_TEMP_UNAVAILABLE_MESSAGE);
                    }
                    continue;
                }
                logger.error("Registration transaction failed ({}, attempts={})",
                        ex.getClass().getSimpleName(), attempt + 1);
                throw new ServiceUnavailableException(REGISTRATION_TEMP_UNAVAILABLE_MESSAGE);
            }
        }
    }

    static boolean hasMongoErrorLabel(Throwable ex, String label) {
        Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        Throwable cursor = ex;
        while (cursor != null && visited.add(cursor)) {
            if (cursor instanceof MongoException mongoEx && mongoEx.hasErrorLabel(label)) {
                return true;
            }
            cursor = cursor.getCause();
        }
        return false;
    }

    private void atomicInvalidatePendingRegistration(
            String challengeId,
            String email,
            String expectedHash,
            int finalAttempts
    ) {
        mongoTemplate.findAndModify(
                Query.query(new Criteria().andOperator(
                        Criteria.where("_id").is(challengeId),
                        Criteria.where("email").is(email),
                        Criteria.where("otpHash").is(expectedHash)
                )),
                new Update()
                        .unset("otpHash")
                        .unset("otpExpiry")
                        .set("otpAttempts", finalAttempts),
                FindAndModifyOptions.options().returnNew(false),
                PendingRegistration.class
        );
    }

    private void atomicRecordPendingRegistrationFailure(
            String challengeId,
            String email,
            String expectedHash,
            long nowMillis
    ) {
        MongoCollection<Document> pendingCol = mongoTemplate.getCollection("pending_registrations");
        Document filter = new Document("_id", challengeId)
                .append("email", email)
                .append("otpHash", expectedHash)
                .append("otpExpiry", new Document("$gt", nowMillis))
                .append("$or", List.of(
                        new Document("otpAttempts", new Document("$lt", MAX_OTP_ATTEMPTS)),
                        new Document("otpAttempts", null)
                ));
        List<Document> pipeline = List.of(
                new Document("$set", new Document(
                        "otpAttempts",
                        new Document("$add", List.of(new Document("$ifNull", List.of("$otpAttempts", 0)), 1))
                ))
        );
        Document updated = pendingCol.findOneAndUpdate(
                filter,
                pipeline,
                new FindOneAndUpdateOptions().returnDocument(ReturnDocument.AFTER)
        );
        if (updated == null) {
            return;
        }
        Number count = updated.get("otpAttempts", Number.class);
        if (count != null && count.intValue() >= MAX_OTP_ATTEMPTS) {
            atomicInvalidatePendingRegistration(challengeId, email, expectedHash, count.intValue());
        }
    }

    public Owner getVerifiedOwnerForSession(String rawEmail) {
        String email = normalizeEmail(rawEmail);
        Owner owner = ownerRepository.findByEmailIgnoreCase(email).orElse(null);
        if (owner == null || !owner.isEmailVerified() || !owner.isActive()) {
            return null;
        }
        return owner;
    }

    // =========================================================
    // GET PROFILE
    // =========================================================

    public OwnerProfileResponse getMyProfile() {

        Owner owner =
                getLoggedInOwner();

        return new OwnerProfileResponse(
                owner.getId(),
                owner.getName(),
                owner.getEmail(),
                owner.getPhone(),
                owner.getRole(),
                owner.getWhatsappNumber(),
                owner.getVerificationStatus(),
                owner.getVerificationRejectionReason(),
                owner.getPendingEmail()
        );
    }

        public String submitVerification(OwnerVerificationRequest request, MultipartFile document)
                        throws IOException {
                Owner owner = getLoggedInOwner();
                if (!owner.isActive()) {
                        throw new IllegalStateException("Account is disabled.");
                }
                if (mongoTemplate == null) {
                        throw new IllegalStateException("Verification persistence is unavailable.");
                }

                VerificationStatus oldStatus = owner.getVerificationStatus();
                if (oldStatus == VerificationStatus.VERIFIED) {
                        throw new IllegalStateException("Your owner profile is already verified.");
                }
                if (oldStatus == VerificationStatus.PENDING) {
                        throw new IllegalStateException("Your verification is already under review.");
                }
                if (document == null || document.isEmpty()) {
                        throw new IllegalArgumentException("A verification document is required.");
                }
                if (document.getSize() > MAX_VERIFICATION_DOCUMENT_BYTES) {
                        throw new IllegalArgumentException("Verification document must be 5 MB or smaller.");
                }

                String contentType = document.getContentType();
                if (contentType == null || !java.util.Set.of("application/pdf", "image/jpeg", "image/png").contains(contentType)) {
                        throw new IllegalArgumentException("Only PDF, JPG, and PNG documents are supported.");
                }

                byte[] documentBytes = document.getBytes();
                if (!hasValidDocumentSignature(documentBytes, contentType)) {
                        throw new IllegalArgumentException("The uploaded file content does not match its file type. Please upload a valid document.");
                }

                String legalName = request.getLegalName().trim();
                if (!legalName.matches("^[\\p{L}][\\p{L} .'-]{1,99}$")) {
                        throw new IllegalArgumentException("Full legal name contains invalid characters.");
                }
                String documentType = request.getDocumentType().trim().toUpperCase(java.util.Locale.ROOT);
                String documentNumber = request.getDocumentNumber().replaceAll("[\\s-]", "").toUpperCase(java.util.Locale.ROOT);
                validateDocumentNumber(documentType, documentNumber);

                String oldPublicId = owner.getVerificationDocumentPublicId();
                String oldResourceType = owner.getVerificationDocumentResourceType();

                // 1. Upload the new document FIRST so any upload failure preserves the old document and DB record intact.
                Map<String, String> uploadedDocument;
                try {
                        uploadedDocument = cloudinaryService.uploadVerificationDocument(document);
                } catch (IOException | RuntimeException exception) {
                        logger.error("Verification document upload failed for owner {} ({})", owner.getId(), exception.getClass().getSimpleName());
                        throw new IllegalStateException("Document upload failed. Please try again in a moment.");
                }

                String newPublicId = uploadedDocument != null ? uploadedDocument.get("publicId") : null;
                if (newPublicId == null || newPublicId.isBlank()) {
                        throw new IllegalStateException("Document upload failed. Please try again in a moment.");
                }
                String newFormat = uploadedDocument.get("format");
                String newResourceType = uploadedDocument.get("resourceType");
                String maskedDocumentNumber = "AADHAAR".equalsIgnoreCase(documentType)
                        ? com.studentpg.common.util.AadhaarUtils.mask(documentNumber)
                        : documentNumber;
                String safeFilename = document.getOriginalFilename() == null
                        ? "verification-document"
                        : document.getOriginalFilename().replaceAll("[^A-Za-z0-9._-]", "_");
                Instant submittedAt = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MILLIS);

                // 2. Persist atomically (guards against concurrent KYC replacement requests).
                try {
                        Query guardQuery = new Query(Criteria.where("_id").is(owner.getId())
                                .and("verificationStatus").is(oldStatus)
                                .and("verificationDocumentPublicId").is(oldPublicId));
                        Update update = new Update()
                                .set("verificationLegalName", legalName)
                                .set("verificationDocumentType", documentType)
                                .set("verificationDocumentNumber", maskedDocumentNumber)
                                .unset("verificationDocumentData")
                                .set("verificationDocumentContentType", contentType)
                                .set("verificationDocumentFilename", safeFilename)
                                .set("verificationDocumentUrl", null)
                                .set("verificationDocumentPublicId", newPublicId)
                                .set("verificationDocumentFormat", newFormat)
                                .set("verificationDocumentResourceType", newResourceType)
                                .set("verificationStatus", VerificationStatus.PENDING)
                                .set("verificationSubmittedAt", submittedAt)
                                .set("verificationReviewedAt", null)
                                .set("verificationReviewedBy", null)
                                .set("verifiedAt", null)
                                .set("verificationRejectionReason", null);
                        Owner updated = mongoTemplate.findAndModify(
                                guardQuery,
                                update,
                                FindAndModifyOptions.options().returnNew(true),
                                Owner.class
                        );
                        if (updated == null) {
                                // Definite atomic conflict: MongoDB confirmed our update did not match/apply.
                                cleanupNewVerificationUploadIfUnreferenced(owner.getId(), newPublicId, newResourceType);
                                throw new IllegalStateException("Your verification is already under review.");
                        }
                        syncVerificationFields(owner, legalName, documentType, maskedDocumentNumber, contentType,
                                safeFilename, newPublicId, newFormat, newResourceType, submittedAt);
                } catch (IllegalStateException ex) {
                        throw ex;
                } catch (RuntimeException persistenceEx) {
                        // Ambiguous DB outcome (e.g., timeout after server commit): preserve the uploaded asset as a recoverable orphan.
                        logger.error("Verification metadata persistence outcome is ambiguous for owner {} ({}); preserving uploaded asset for reconciliation",
                                owner.getId(), persistenceEx.getClass().getSimpleName());
                        throw new IllegalStateException("Unable to save verification submission. Please try again in a moment.");
                }

                // 3. ONLY AFTER successful persistence, delete old document when confirmed unreferenced by any owner record.
                if (oldPublicId != null && !oldPublicId.isBlank() && !oldPublicId.equals(newPublicId)) {
                        try {
                                boolean stillReferenced = isVerificationPublicIdReferenced(oldPublicId);
                                if (!stillReferenced) {
                                        deleteVerificationAsset(oldPublicId, oldResourceType);
                                }
                        } catch (Exception ex) {
                                logger.warn("Failed to delete previous verification document for owner {} ({})", owner.getId(), ex.getClass().getSimpleName());
                        }
                }

                return "Verification submitted successfully. Our team will review your information.";
        }

        private void syncVerificationFields(
                Owner owner,
                String legalName,
                String documentType,
                String maskedDocumentNumber,
                String contentType,
                String safeFilename,
                String newPublicId,
                String newFormat,
                String newResourceType,
                Instant submittedAt
        ) {
                owner.setVerificationLegalName(legalName);
                owner.setVerificationDocumentType(documentType);
                owner.setVerificationDocumentNumber(maskedDocumentNumber);
                owner.setVerificationDocumentData(null);
                owner.setVerificationDocumentContentType(contentType);
                owner.setVerificationDocumentFilename(safeFilename);
                owner.setVerificationDocumentUrl(null);
                owner.setVerificationDocumentPublicId(newPublicId);
                owner.setVerificationDocumentFormat(newFormat);
                owner.setVerificationDocumentResourceType(newResourceType);
                owner.setVerificationStatus(VerificationStatus.PENDING);
                owner.setVerificationSubmittedAt(submittedAt);
                owner.setVerificationReviewedAt(null);
                owner.setVerificationReviewedBy(null);
                owner.setVerifiedAt(null);
                owner.setVerificationRejectionReason(null);
        }

        private void cleanupNewVerificationUploadIfUnreferenced(String ownerId, String newPublicId, String newResourceType) {
                try {
                        // Fail closed: only delete when DB confirms the owner exists and no record references this upload.
                        Owner current = ownerRepository.findById(ownerId).orElse(null);
                        if (current == null || newPublicId.equals(current.getVerificationDocumentPublicId())) {
                                return;
                        }
                        if (isVerificationPublicIdReferenced(newPublicId)) {
                                return;
                        }
                        deleteVerificationAsset(newPublicId, newResourceType);
                } catch (Exception cleanupEx) {
                        logger.warn("Unable to confirm or clean up unreferenced verification upload for owner {} ({})",
                                ownerId, cleanupEx.getClass().getSimpleName());
                }
        }

        private boolean isVerificationPublicIdReferenced(String publicId) {
                if (mongoTemplate == null || publicId == null || publicId.isBlank()) {
                        // Fail closed when reference state cannot be verified.
                        return true;
                }
                return mongoTemplate.exists(
                        Query.query(Criteria.where("verificationDocumentPublicId").is(publicId)),
                        Owner.class
                );
        }

        private void deleteVerificationAsset(String publicId, String resourceType) throws IOException {
                if (resourceType == null || resourceType.isBlank()) {
                        cloudinaryService.deleteVerificationDocument(publicId);
                } else {
                        cloudinaryService.deleteVerificationDocument(publicId, resourceType);
                }
        }

        private void validateDocumentNumber(String documentType, String documentNumber) {
                if (!"AADHAAR".equals(documentType)) {
                        throw new IllegalArgumentException("Only Aadhaar verification is supported.");
                }
                if (!documentNumber.matches("\\d{12}")) {
                        throw new IllegalArgumentException("Invalid AADHAAR number. Use 12 digits.");
                }
        }

        private boolean hasValidDocumentSignature(byte[] bytes, String contentType) {
                if (bytes.length < 4) {
                        return false;
                }
                return switch (contentType) {
                        case "application/pdf" -> bytes[0] == '%' && bytes[1] == 'P' && bytes[2] == 'D' && bytes[3] == 'F';
                        case "image/jpeg" -> bytes.length >= 3 && (bytes[0] & 0xFF) == 0xFF
                                && (bytes[1] & 0xFF) == 0xD8 && (bytes[2] & 0xFF) == 0xFF;
                        case "image/png" -> bytes.length >= 8 && (bytes[0] & 0xFF) == 0x89
                                && bytes[1] == 'P' && bytes[2] == 'N' && bytes[3] == 'G'
                                && (bytes[4] & 0xFF) == 0x0D && (bytes[5] & 0xFF) == 0x0A
                                && (bytes[6] & 0xFF) == 0x1A && (bytes[7] & 0xFF) == 0x0A;
                        default -> false;
                };
        }

    // =========================================================
    // UPDATE PROFILE
    // =========================================================

    @org.springframework.cache.annotation.CacheEvict(
            value = {"approvedPgs", "pgDetails", "searchSuggestions", "pgSearch"},
            allEntries = true
    )
    public String updateMyProfile(
            UpdateOwnerProfileRequest request
    ) {
        Owner owner = getLoggedInOwner();
        String newEmail = normalizeEmail(request.getEmail());
        boolean emailChanged = !newEmail.equalsIgnoreCase(owner.getEmail());

        String trimmedName = request.getName().trim();
        String trimmedPhone = request.getPhone().trim();
        String trimmedWhatsapp = request.getWhatsappNumber() == null
                ? null
                : request.getWhatsappNumber().trim();

        if (!emailChanged) {
            if (mongoTemplate == null) {
                throw new IllegalStateException("Profile persistence is unavailable.");
            }
            Owner updatedProfile = mongoTemplate.findAndModify(
                    activeOwnerAuthorizationGuard(owner),
                    new Update()
                            .set("name", trimmedName)
                            .set("phone", trimmedPhone)
                            .set("whatsappNumber", trimmedWhatsapp),
                    FindAndModifyOptions.options().returnNew(true),
                    Owner.class
            );
            if (updatedProfile == null) {
                throw new ConflictException("Your account state changed. Please log in again.");
            }
            return "Profile updated successfully";
        }

        // Email change requires OTP infrastructure, current password verification, and persistent rate limiting.
        requireOtpInfrastructure();

        String currentPassword = request.getCurrentPassword();
        if (currentPassword == null || currentPassword.isBlank()) {
            throw new IllegalArgumentException("Current password is required to change your email address.");
        }

        long now = System.currentTimeMillis();
        OtpRateLimitService.ReservationResult pwReservation =
                otpRateLimitService.reserveEmailChangePasswordCheck(owner.getId(), now);
        if (pwReservation.status() == OtpRateLimitService.Status.UNAVAILABLE) {
            throw new IllegalStateException("Unable to process email change request right now. Please try again in a moment.");
        }
        if (!pwReservation.isAllowed()) {
            throw new RateLimitExceededException(
                    "Too many incorrect password attempts. Please try again later.",
                    pwReservation.retryAfterSeconds()
            );
        }

        if (owner.getPassword() == null || !passwordEncoder.matches(currentPassword, owner.getPassword())) {
            throw new BadCredentialsException("Current password is incorrect.");
        }
        otpRateLimitService.resetEmailChangePasswordCheck(owner.getId());

        if (adminRepository.existsByEmailIgnoreCase(newEmail)) {
            throw new DuplicateKeyException("Email already exists");
        }

        Owner existingOwner = ownerRepository.findByEmailIgnoreCase(newEmail).orElse(null);
        if (existingOwner != null && !existingOwner.getId().equals(owner.getId())) {
            throw new DuplicateKeyException("Email already exists");
        }

        OtpRateLimitService.ReservationResult otpReservation =
                otpRateLimitService.reserveOtpIssuance(OtpPurpose.EMAIL_CHANGE, newEmail, now);
        if (otpReservation.status() == OtpRateLimitService.Status.UNAVAILABLE) {
            throw new IllegalStateException("Unable to process email change request right now. Please try again in a moment.");
        }
        if (otpReservation.status() == OtpRateLimitService.Status.COOLDOWN) {
            throw new RateLimitExceededException(
                    "Please wait before requesting another verification code.",
                    otpReservation.retryAfterSeconds()
            );
        }
        if (otpReservation.status() == OtpRateLimitService.Status.HOURLY_LIMIT) {
            throw new RateLimitExceededException(
                    "Too many email-change verification requests. Please try again later.",
                    otpReservation.retryAfterSeconds()
            );
        }

        String otp = otpCryptoService.generateOtp();
        String otpHash = otpCryptoService.createEncodedChallengeHash(
                OtpPurpose.EMAIL_CHANGE, owner.getId(), newEmail, otp);

        // Keep existing verified email and active session intact until pendingEmail is verified.
        // Bind initiation atomically to the exact password hash, tokenVersion, email, and active state
        // verified above so concurrent reset/change/revocation/deactivation cannot be bypassed.
        Owner updated = mongoTemplate.findAndModify(
                activeOwnerAuthorizationGuard(owner),
                new Update()
                        .set("name", trimmedName)
                        .set("phone", trimmedPhone)
                        .set("whatsappNumber", trimmedWhatsapp)
                        .set("pendingEmail", newEmail)
                        .set("emailChangeOtpHash", otpHash)
                        .set("emailChangeOtpExpiry", now + OTP_VALID_MILLIS)
                        .set("emailChangeOtpAttempts", 0),
                FindAndModifyOptions.options().returnNew(true),
                Owner.class
        );
        if (updated == null) {
            throw new ConflictException("Your account state changed. Please log in again.");
        }

        sendOtpEmailOrThrow("email-change", () -> emailService.sendRegistrationOtpEmail(newEmail, otp));
        return "Verification code sent to your new email address. Your current email stays active until verified.";
    }

    @org.springframework.cache.annotation.CacheEvict(
            value = {"approvedPgs", "pgDetails", "searchSuggestions", "pgSearch"},
            allEntries = true
    )
    public String verifyEmailChange(VerifyEmailChangeRequest request) {
        Owner owner = getLoggedInOwner();
        requireOtpInfrastructure();

        String pendingEmail = owner.getPendingEmail();
        String storedHash = owner.getEmailChangeOtpHash();
        Long expiry = owner.getEmailChangeOtpExpiry();
        if (pendingEmail == null || pendingEmail.isBlank()
                || storedHash == null || storedHash.isBlank() || expiry == null
                || !otpCryptoService.isValidStoredChallengeFormat(storedHash)) {
            return GENERIC_EMAIL_CHANGE_FAIL_MESSAGE;
        }
        String normalizedPendingEmail = normalizeEmail(pendingEmail);
        String otp = request.getOtp() == null ? "" : request.getOtp().trim();

        long now = System.currentTimeMillis();
        Criteria pendingMatch = Criteria.where("pendingEmail").is(normalizedPendingEmail);
        if (now > expiry) {
            atomicInvalidateEmailChangeChallenge(owner.getId(), normalizedPendingEmail, storedHash, 0);
            return GENERIC_EMAIL_CHANGE_FAIL_MESSAGE;
        }
        if (owner.getEmailChangeOtpAttempts() >= MAX_OTP_ATTEMPTS) {
            atomicInvalidateEmailChangeChallenge(owner.getId(), normalizedPendingEmail, storedHash, MAX_OTP_ATTEMPTS);
            return GENERIC_EMAIL_CHANGE_FAIL_MESSAGE;
        }

        if (!otpCryptoService.verifyStoredOtp(OtpPurpose.EMAIL_CHANGE, owner.getId(), normalizedPendingEmail, storedHash, otp)) {
            atomicRecordFailedAttemptAndMaybeInvalidate(
                    owner.getId(),
                    "emailChangeOtpHash",
                    storedHash,
                    "emailChangeOtpExpiry",
                    "emailChangeOtpAttempts",
                    now,
                    pendingMatch
            );
            return GENERIC_EMAIL_CHANGE_FAIL_MESSAGE;
        }

        // Recheck email uniqueness immediately before claiming the new email.
        if (adminRepository.existsByEmailIgnoreCase(normalizedPendingEmail)) {
            atomicInvalidateEmailChangeChallenge(owner.getId(), normalizedPendingEmail, storedHash, 0);
            throw new ConflictException("Email address is already in use.");
        }
        Owner conflict = ownerRepository.findByEmailIgnoreCase(normalizedPendingEmail).orElse(null);
        if (conflict != null && !conflict.getId().equals(owner.getId())) {
            atomicInvalidateEmailChangeChallenge(owner.getId(), normalizedPendingEmail, storedHash, 0);
            throw new ConflictException("Email address is already in use.");
        }

        Query consumeQuery = Query.query(new Criteria().andOperator(
                Criteria.where("_id").is(owner.getId()),
                Criteria.where("email").is(owner.getEmail()),
                Criteria.where("emailVerified").is(true),
                Criteria.where("active").is(true),
                tokenVersionCriteria(owner.getTokenVersion()),
                Criteria.where("pendingEmail").is(normalizedPendingEmail),
                Criteria.where("emailChangeOtpHash").is(storedHash),
                Criteria.where("emailChangeOtpExpiry").gt(now),
                activeAttemptsCriteria("emailChangeOtpAttempts")
        ));
        Update consumeUpdate = new Update()
                .set("email", normalizedPendingEmail)
                .set("emailVerified", true)
                .set("active", true)
                .unset("pendingEmail")
                .unset("emailChangeOtpHash")
                .unset("emailChangeOtpExpiry")
                .set("emailChangeOtpAttempts", 0)
                .unset("resetOtpHash")
                .unset("resetOtpExpiry")
                .set("resetOtpAttempts", 0)
                .inc("tokenVersion", 1L);

        Owner updated;
        try {
            updated = mongoTemplate.findAndModify(
                    consumeQuery,
                    consumeUpdate,
                    FindAndModifyOptions.options().returnNew(true),
                    Owner.class
            );
        } catch (DuplicateKeyException ex) {
            atomicInvalidateEmailChangeChallenge(owner.getId(), normalizedPendingEmail, storedHash, 0);
            throw new ConflictException("Email address is already in use.");
        }
        if (updated == null) {
            return GENERIC_EMAIL_CHANGE_FAIL_MESSAGE;
        }

        return EMAIL_CHANGE_VERIFIED_MESSAGE;
    }

    // =========================================================
    // CHANGE PASSWORD
    // =========================================================

    public String changePassword(
            ChangePasswordRequest request
    ) {

        Owner owner =
                getLoggedInOwner();

        if (owner.getPassword() == null || !passwordEncoder.matches(
                request.getOldPassword(),
                owner.getPassword()
        )) {

            return "Old password is incorrect";
        }

        if (passwordEncoder.matches(
                request.getNewPassword(),
                owner.getPassword()
        )) {

            return "New password must be different from the old password";
        }
        validatePassword(request.getNewPassword());
        if (mongoTemplate == null) {
            throw new IllegalStateException("Password update service is unavailable.");
        }
        String encodedPassword = passwordEncoder.encode(request.getNewPassword());
        Owner updated = mongoTemplate.findAndModify(
                activeOwnerAuthorizationGuard(owner),
                new Update()
                        .set("password", encodedPassword)
                        .set("failedLoginAttempts", 0)
                        .unset("lockedUntil")
                        .unset("resetOtpHash")
                        .unset("resetOtpExpiry")
                        .set("resetOtpAttempts", 0)
                        .unset("pendingEmail")
                        .unset("emailChangeOtpHash")
                        .unset("emailChangeOtpExpiry")
                        .set("emailChangeOtpAttempts", 0)
                        .inc("tokenVersion", 1L),
                FindAndModifyOptions.options().returnNew(true),
                Owner.class
        );
        if (updated == null) {
            throw new ConflictException("Password was updated by another request. Please try again.");
        }
        owner.setPassword(encodedPassword);
        owner.setTokenVersion(updated.getTokenVersion());

        return "Password changed successfully";
    }

    // =========================================================
    // FORGOT PASSWORD
    // =========================================================

  public String forgotPassword(
        ForgotPasswordRequest request
) {
    String email = normalizeEmail(request.getEmail());
    requireOtpInfrastructure();

    Owner owner = ownerRepository.findByEmailIgnoreCase(email).orElse(null);
    if (owner == null) {
        return GENERIC_FORGOT_PASSWORD_MESSAGE;
    }

    long now = System.currentTimeMillis();
    OtpRateLimitService.ReservationResult reservation =
            otpRateLimitService.reserveOtpIssuance(OtpPurpose.PASSWORD_RESET, email, now);
    if (reservation.status() == OtpRateLimitService.Status.UNAVAILABLE) {
        throw new IllegalStateException("Unable to process password reset request right now. Please try again in a moment.");
    }
    if (!reservation.isAllowed()) {
        return GENERIC_FORGOT_PASSWORD_MESSAGE;
    }

    String otp = otpCryptoService.generateOtp();
    String otpHash = otpCryptoService.createEncodedChallengeHash(
            OtpPurpose.PASSWORD_RESET, owner.getId(), email, otp);

    Owner updated = mongoTemplate.findAndModify(
            Query.query(Criteria.where("_id").is(owner.getId())),
            new Update()
                    .set("resetOtpHash", otpHash)
                    .set("resetOtpExpiry", now + OTP_VALID_MILLIS)
                    .set("resetOtpAttempts", 0),
            FindAndModifyOptions.options().returnNew(true),
            Owner.class
    );
    if (updated == null) {
        return GENERIC_FORGOT_PASSWORD_MESSAGE;
    }

    sendOtpEmailSafely("password-reset", () -> emailService.sendOtpEmail(email, otp));
    return GENERIC_FORGOT_PASSWORD_MESSAGE;
}

    // =========================================================
    // RESET PASSWORD
    // =========================================================

    public String resetPassword(
            ResetPasswordRequest request
    ) {
        String email = normalizeEmail(request.getEmail());
        String submittedOtp = request.getOtp() == null ? "" : request.getOtp().trim();
        validatePassword(request.getNewPassword());
        requireOtpInfrastructure();

        Owner owner = ownerRepository.findByEmailIgnoreCase(email).orElse(null);
        if (owner == null) {
            return GENERIC_RESET_FAIL_MESSAGE;
        }

        String storedHash = owner.getResetOtpHash();
        Long expiry = owner.getResetOtpExpiry();
        if (storedHash == null || storedHash.isBlank() || expiry == null
                || !otpCryptoService.isValidStoredChallengeFormat(storedHash)) {
            return GENERIC_RESET_FAIL_MESSAGE;
        }

        long now = System.currentTimeMillis();
        if (now > expiry) {
            atomicInvalidateChallenge(owner.getId(), "resetOtpHash", storedHash,
                    "resetOtpExpiry", "resetOtpAttempts", 0, null);
            return GENERIC_RESET_FAIL_MESSAGE;
        }

        if (owner.getResetOtpAttempts() >= MAX_OTP_ATTEMPTS) {
            atomicInvalidateChallenge(owner.getId(), "resetOtpHash", storedHash,
                    "resetOtpExpiry", "resetOtpAttempts", MAX_OTP_ATTEMPTS, null);
            return GENERIC_RESET_FAIL_MESSAGE;
        }

        if (!otpCryptoService.verifyStoredOtp(OtpPurpose.PASSWORD_RESET, owner.getId(), email, storedHash, submittedOtp)) {
            atomicRecordFailedAttemptAndMaybeInvalidate(
                    owner.getId(),
                    "resetOtpHash",
                    storedHash,
                    "resetOtpExpiry",
                    "resetOtpAttempts",
                    now,
                    null
            );
            return GENERIC_RESET_FAIL_MESSAGE;
        }

        Query consumeQuery = Query.query(new Criteria().andOperator(
                Criteria.where("_id").is(owner.getId()),
                Criteria.where("resetOtpHash").is(storedHash),
                Criteria.where("resetOtpExpiry").gt(now),
                activeAttemptsCriteria("resetOtpAttempts")
        ));
        Update consumeUpdate = new Update()
                .set("password", passwordEncoder.encode(request.getNewPassword()))
                .unset("resetOtpHash")
                .unset("resetOtpExpiry")
                .set("resetOtpAttempts", 0)
                .unset("pendingEmail")
                .unset("emailChangeOtpHash")
                .unset("emailChangeOtpExpiry")
                .set("emailChangeOtpAttempts", 0)
                .unset("registrationOtpHash")
                .unset("registrationOtpExpiry")
                .set("registrationOtpAttempts", 0)
                .set("failedLoginAttempts", 0)
                .unset("lockedUntil")
                .inc("tokenVersion", 1L);

        Owner updated = mongoTemplate.findAndModify(
                consumeQuery,
                consumeUpdate,
                FindAndModifyOptions.options().returnNew(true),
                Owner.class
        );
        if (updated == null) {
            return GENERIC_RESET_FAIL_MESSAGE;
        }

        logger.info("Password reset completed for owner id {}", owner.getId());
        return "Password reset successfully.";
    }

    // =========================================================
    // UPLOAD PROFILE IMAGE
    // =========================================================

    public String uploadProfileImage(
            MultipartFile image
    ) throws IOException {

        if (!com.studentpg.common.util.ImageValidator.isValidImage(image)) {
            throw new IllegalArgumentException("Invalid image file. Only valid JPEG, PNG, WebP, and GIF images up to 5MB are allowed.");
        }

        Owner owner =
                getLoggedInOwner();
        if (mongoTemplate == null) {
            throw new IllegalStateException("Profile image persistence is unavailable.");
        }

        // Upload new image first
        Map<String, String> uploadedImage =
                cloudinaryService.uploadProfileImage(
                        image
                );

        String newUrl = uploadedImage.get("url");
        String newPublicId = uploadedImage.get("publicId");
        if (newUrl == null || newUrl.isBlank() || newPublicId == null || newPublicId.isBlank()) {
            throw new IllegalStateException("Profile image upload failed. Please try again.");
        }

        Owner previous;
        try {
            previous = mongoTemplate.findAndModify(
                    activeOwnerAuthorizationGuard(owner),
                    new Update()
                            .set("profileImageUrl", newUrl)
                            .set("profileImagePublicId", newPublicId),
                    FindAndModifyOptions.options().returnNew(false),
                    Owner.class
            );
        } catch (RuntimeException persistenceEx) {
            logger.error("Profile image persistence outcome is ambiguous for owner {} ({}); preserving uploaded asset",
                    owner.getId(), persistenceEx.getClass().getSimpleName());
            throw new IllegalStateException("Unable to save profile image. Please try again.");
        }
        if (previous == null) {
            throw new ConflictException("Your account state changed. Please log in again.");
        }

        String oldPublicId = previous.getProfileImagePublicId();
        // Delete old image only after confirmed atomic replacement.
        if (oldPublicId != null && !oldPublicId.isBlank() && !oldPublicId.equals(newPublicId)) {
            try {
                cloudinaryService.deleteImage(oldPublicId);
            } catch (Exception ex) {
                logger.warn("Old profile image could not be deleted for owner {} ({})",
                        owner.getId(), ex.getClass().getSimpleName());
            }
        }

        return "Profile image uploaded successfully.";
    }

    // =========================================================
    // DELETE PROFILE IMAGE
    // =========================================================

    public String deleteProfileImage()
            throws IOException {

        Owner owner =
                getLoggedInOwner();
        if (mongoTemplate == null) {
            throw new IllegalStateException("Profile image persistence is unavailable.");
        }

        String publicId =
                owner.getProfileImagePublicId();

        if (publicId == null
                || publicId.isBlank()) {

            return "Profile image not found.";
        }

        // Remove the DB reference atomically first so ambiguous/failed DB writes never delete live media.
        Owner previous = mongoTemplate.findAndModify(
                Query.query(new Criteria().andOperator(
                        Criteria.where("_id").is(owner.getId()),
                        Criteria.where("email").is(owner.getEmail()),
                        Criteria.where("password").is(owner.getPassword()),
                        Criteria.where("emailVerified").is(true),
                        Criteria.where("active").is(true),
                        tokenVersionCriteria(owner.getTokenVersion()),
                        Criteria.where("profileImagePublicId").is(publicId)
                )),
                new Update()
                        .unset("profileImageUrl")
                        .unset("profileImagePublicId"),
                FindAndModifyOptions.options().returnNew(false),
                Owner.class
        );
        if (previous == null) {
            return "Profile image not found.";
        }

        try {
            cloudinaryService.deleteImage(publicId);
        } catch (Exception ex) {
            logger.warn("Deleted profile image cleanup failed for owner {} ({})",
                    owner.getId(), ex.getClass().getSimpleName());
        }

        return "Profile image deleted successfully.";
    }

    // =========================================================
    // OTP ATOMICITY & HELPERS
    // =========================================================

    private void requireOtpInfrastructure() {
        if (mongoTemplate == null || otpCryptoService == null || otpRateLimitService == null) {
            throw new IllegalStateException("OTP security service is unavailable.");
        }
    }

    private boolean sendOtpEmailSafely(String purposeLabel, Runnable emailSender) {
        try {
            emailSender.run();
            return true;
        } catch (RuntimeException ex) {
            logger.error("OTP email delivery failed for purpose {} ({})", purposeLabel, ex.getClass().getSimpleName());
            return false;
        }
    }

    private void sendOtpEmailOrThrow(String purposeLabel, Runnable emailSender) {
        if (!sendOtpEmailSafely(purposeLabel, emailSender)) {
            throw new IllegalStateException("Unable to send verification OTP email. Please try again in a moment.");
        }
    }

    private static Criteria tokenVersionCriteria(long expectedVersion) {
        if (expectedVersion == 0L) {
            return new Criteria().orOperator(
                    Criteria.where("tokenVersion").is(0L),
                    Criteria.where("tokenVersion").is(null)
            );
        }
        return Criteria.where("tokenVersion").is(expectedVersion);
    }

    private static Query activeOwnerAuthorizationGuard(Owner owner) {
        return Query.query(new Criteria().andOperator(
                Criteria.where("_id").is(owner.getId()),
                Criteria.where("email").is(owner.getEmail()),
                Criteria.where("password").is(owner.getPassword()),
                Criteria.where("emailVerified").is(true),
                Criteria.where("active").is(true),
                tokenVersionCriteria(owner.getTokenVersion())
        ));
    }

    private static Criteria activeAttemptsCriteria(String attemptsField) {
        return new Criteria().orOperator(
                Criteria.where(attemptsField).lt(MAX_OTP_ATTEMPTS),
                Criteria.where(attemptsField).is(null)
        );
    }

    private void atomicInvalidateChallenge(
            String ownerId,
            String hashField,
            String expectedHash,
            String expiryField,
            String attemptsField,
            int finalAttempts,
            Criteria extraCriteria
    ) {
        List<Criteria> conditions = new java.util.ArrayList<>();
        conditions.add(Criteria.where("_id").is(ownerId));
        conditions.add(Criteria.where(hashField).is(expectedHash));
        if (extraCriteria != null) {
            conditions.add(extraCriteria);
        }
        mongoTemplate.findAndModify(
                Query.query(new Criteria().andOperator(conditions.toArray(new Criteria[0]))),
                new Update().unset(hashField).unset(expiryField).set(attemptsField, finalAttempts),
                FindAndModifyOptions.options().returnNew(false),
                Owner.class
        );
    }

    private void atomicInvalidateEmailChangeChallenge(
            String ownerId,
            String pendingEmail,
            String expectedHash,
            int finalAttempts
    ) {
        mongoTemplate.findAndModify(
                Query.query(new Criteria().andOperator(
                        Criteria.where("_id").is(ownerId),
                        Criteria.where("pendingEmail").is(pendingEmail),
                        Criteria.where("emailChangeOtpHash").is(expectedHash)
                )),
                new Update()
                        .unset("pendingEmail")
                        .unset("emailChangeOtpHash")
                        .unset("emailChangeOtpExpiry")
                        .set("emailChangeOtpAttempts", finalAttempts),
                FindAndModifyOptions.options().returnNew(false),
                Owner.class
        );
    }

    private void atomicRecordFailedAttemptAndMaybeInvalidate(
            String ownerId,
            String hashField,
            String expectedHash,
            String expiryField,
            String attemptsField,
            long nowMillis,
            Criteria extraCriteria
    ) {
        MongoCollection<Document> owners = mongoTemplate.getCollection("owners");
        Object idQueryValue = ObjectId.isValid(ownerId) ? new ObjectId(ownerId) : ownerId;
        Document filter = new Document("_id", idQueryValue)
                .append(hashField, expectedHash)
                .append(expiryField, new Document("$gt", nowMillis))
                .append("$or", List.of(
                        new Document(attemptsField, new Document("$lt", MAX_OTP_ATTEMPTS)),
                        new Document(attemptsField, null)
                ));
        if (extraCriteria != null) {
            filter.putAll(extraCriteria.getCriteriaObject());
        }

        // Aggregation-pipeline increment handles legacy missing/null attempt counts atomically.
        List<Document> pipeline = List.of(
                new Document("$set", new Document(
                        attemptsField,
                        new Document("$add", List.of(new Document("$ifNull", List.of("$" + attemptsField, 0)), 1))
                ))
        );

        Document updated = owners.findOneAndUpdate(
                filter,
                pipeline,
                new FindOneAndUpdateOptions().returnDocument(ReturnDocument.AFTER)
        );
        if (updated == null) {
            return;
        }
        Number count = updated.get(attemptsField, Number.class);
        if (count != null && count.intValue() >= MAX_OTP_ATTEMPTS) {
            if ("emailChangeOtpHash".equals(hashField) && extraCriteria != null) {
                Object pendingVal = extraCriteria.getCriteriaObject().get("pendingEmail");
                if (pendingVal instanceof String pendingEmailStr) {
                    atomicInvalidateEmailChangeChallenge(ownerId, pendingEmailStr, expectedHash, count.intValue());
                    return;
                }
            }
            atomicInvalidateChallenge(ownerId, hashField, expectedHash, expiryField, attemptsField,
                    count.intValue(), extraCriteria);
        }
    }

    // =========================================================
    // EMAIL NORMALIZATION
    // =========================================================

    private String normalizeEmail(
            String email
    ) {

        if (email == null
                || email.isBlank()) {

            throw new IllegalArgumentException(
                    "Email is required"
            );
        }

        return email.trim()
                .toLowerCase();
    }
}
