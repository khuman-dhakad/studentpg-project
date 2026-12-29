package com.studentpg.modules.owner.service;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.FindOneAndUpdateOptions;
import com.studentpg.infrastructure.cloudinary.CloudinaryService;
import com.studentpg.infrastructure.email.EmailService;
import com.studentpg.modules.admin.repository.AdminRepository;
import com.studentpg.modules.owner.dto.request.OwnerRegisterRequest;
import com.studentpg.modules.owner.dto.request.OwnerRegisterVerifyRequest;
import com.studentpg.modules.owner.dto.request.ResendRegistrationOtpRequest;
import com.studentpg.modules.owner.dto.request.UpdateOwnerProfileRequest;
import com.studentpg.modules.owner.entity.Owner;
import com.studentpg.modules.owner.entity.PendingRegistration;
import com.studentpg.modules.owner.repository.OwnerRepository;
import com.studentpg.security.jwt.JwtService;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.mail.MailSendException;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.client.RestClientException;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OwnerRegistrationAndOtpRegressionTest {

    @Mock
    private OwnerRepository ownerRepository;

    @Mock
    private AdminRepository adminRepository;

    @Mock
    private JwtService jwtService;

    @Mock
    private CloudinaryService cloudinaryService;

    @Mock
    private EmailService emailService;

    @Mock
    private PasswordEncoder passwordEncoder;

    @Mock
    private MongoTemplate mongoTemplate;

    @Mock
    private OtpRateLimitService otpRateLimitService;

    @Mock
    private PlatformTransactionManager transactionManager;

    private OtpCryptoService otpCryptoService;
    private OwnerService ownerService;

    private Validator validator;

    @BeforeEach
    void setUp() {
        validator = Validation.buildDefaultValidatorFactory().getValidator();
        otpCryptoService = new OtpCryptoService(
                "unit-test-otp-hmac-secret-at-least-32-bytes-long-2026",
                "unit-test-jwt-secret-distinct-at-least-64-bytes-long-2026"
        );
        ownerService = new OwnerService(
                ownerRepository,
                adminRepository,
                jwtService,
                cloudinaryService,
                emailService,
                passwordEncoder,
                mongoTemplate,
                otpCryptoService,
                otpRateLimitService,
                transactionManager
        );
        lenient().when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        lenient().when(otpRateLimitService.reserveOtpIssuance(any(), anyString(), anyLong()))
                .thenReturn(new OtpRateLimitService.ReservationResult(OtpRateLimitService.Status.ALLOWED, 0L));
        lenient().when(otpRateLimitService.reserveEmailChangePasswordCheck(anyString(), anyLong()))
                .thenReturn(new OtpRateLimitService.ReservationResult(OtpRateLimitService.Status.ALLOWED, 0L));
    }

    @Nested
    @DisplayName("Fix A & SPG-QA-001: Owner Registration Validation")
    class RegistrationValidationTests {

        @Test
        @DisplayName("Valid registration with optional WhatsApp number omitted succeeds")
        void registrationWithoutWhatsappSucceeds() {
            OwnerRegisterRequest request = new OwnerRegisterRequest(
                    "Al", "host@example.com", "SecurePassword123", "9876543210", null
            );

            Set<ConstraintViolation<OwnerRegisterRequest>> violations = validator.validate(request);
            assertThat(violations).isEmpty();
        }

        @Test
        @DisplayName("Valid registration with empty string WhatsApp number succeeds")
        void registrationWithEmptyWhatsappSucceeds() {
            OwnerRegisterRequest request = new OwnerRegisterRequest(
                    "Rajesh", "host@example.com", "SecurePassword123", "9876543210", ""
            );

            Set<ConstraintViolation<OwnerRegisterRequest>> violations = validator.validate(request);
            assertThat(violations).isEmpty();
        }

        @Test
        @DisplayName("Valid registration with valid 10-digit WhatsApp number succeeds")
        void registrationWithValidWhatsappSucceeds() {
            OwnerRegisterRequest request = new OwnerRegisterRequest(
                    "Pooja Sharma", "pooja@example.com", "SecurePassword123", "9876543210", "9876543211"
            );

            Set<ConstraintViolation<OwnerRegisterRequest>> violations = validator.validate(request);
            assertThat(violations).isEmpty();
        }

        @Test
        @DisplayName("Invalid WhatsApp format (non-Indian mobile pattern) fails validation")
        void registrationWithInvalidWhatsappFails() {
            OwnerRegisterRequest request = new OwnerRegisterRequest(
                    "Pooja Sharma", "pooja@example.com", "SecurePassword123", "9876543210", "12345"
            );

            Set<ConstraintViolation<OwnerRegisterRequest>> violations = validator.validate(request);
            assertThat(violations).hasSize(1);
            assertThat(violations.iterator().next().getMessage()).contains("Invalid Indian WhatsApp number");
        }

        @Test
        @DisplayName("Boundary name length: 2 characters succeeds, 1 character fails")
        void boundaryNameLengthValidation() {
            OwnerRegisterRequest validTwoChar = new OwnerRegisterRequest(
                    "Om", "om@example.com", "SecurePassword123", "9876543210", ""
            );
            assertThat(validator.validate(validTwoChar)).isEmpty();

            OwnerRegisterRequest invalidOneChar = new OwnerRegisterRequest(
                    "O", "om@example.com", "SecurePassword123", "9876543210", ""
            );
            Set<ConstraintViolation<OwnerRegisterRequest>> violations = validator.validate(invalidOneChar);
            assertThat(violations).hasSize(1);
            assertThat(violations.iterator().next().getMessage()).contains("Name must be between 2 and 50 characters");
        }

        @Test
        @DisplayName("Duplicate verified email returns uniform anti-enumeration message without saving or sending email")
        void duplicateVerifiedEmailThrowsException() {
            when(ownerRepository.existsByEmailIgnoreCase("verified@example.com")).thenReturn(true);

            OwnerRegisterRequest request = new OwnerRegisterRequest(
                    "John Doe", "verified@example.com", "Password123", "9876543210", ""
            );

            OwnerService.RegistrationResult result = ownerService.registerOwnerWithChallenge(request);
            assertThat(result.message()).isEqualTo(OwnerService.GENERIC_REGISTER_MESSAGE);
            assertThat(result.challengeId()).matches("^[0-9a-f]{32}$");
            verify(emailService, never()).sendRegistrationOtpEmail(anyString(), anyString(), any());
            verify(mongoTemplate, never()).insert(any(PendingRegistration.class));
        }
    }

    @Nested
    @DisplayName("Fix B & SPG-QA-002: Resend Registration OTP")
    class ResendOtpTests {

        private final String challengeId = "0123456789abcdef0123456789abcdef";

        @Test
        @DisplayName("Resending OTP targets exact pending challenge, generates new HMAC challenge, and sends email")
        void resendOtpSuccess() {
            PendingRegistration pending = new PendingRegistration();
            pending.setId(challengeId);
            pending.setEmail("pending@example.com");
            pending.setName("Sunrise PG");
            pending.setPasswordHash("bcrypt-hash");
            pending.setOtpHash("old_hash");
            pending.setExpiresAt(java.time.Instant.now().plusSeconds(3600));
            when(mongoTemplate.findOne(any(Query.class), eq(PendingRegistration.class))).thenReturn(pending);
            when(mongoTemplate.findAndModify(any(Query.class), any(Update.class), any(FindAndModifyOptions.class), eq(PendingRegistration.class)))
                    .thenReturn(pending);

            String result = ownerService.resendRegistrationOtp(new ResendRegistrationOtpRequest("pending@example.com", challengeId));

            assertThat(result).isEqualTo(OwnerService.GENERIC_RESEND_MESSAGE);
            verify(emailService).sendRegistrationOtpEmail(eq("pending@example.com"), anyString(), eq("Sunrise PG"));
            ArgumentCaptor<Update> updateCaptor = ArgumentCaptor.forClass(Update.class);
            verify(mongoTemplate).findAndModify(any(Query.class), updateCaptor.capture(), any(FindAndModifyOptions.class), eq(PendingRegistration.class));
            String updateDoc = updateCaptor.getValue().getUpdateObject().toJson();
            assertThat(updateDoc).contains("otpHash").contains("v2:").doesNotContain("old_hash");
        }

        @Test
        @DisplayName("Rapid repeated resend attempts within 60s cooldown return uniform message and send no email")
        void rapidResendViolatesCooldown() {
            PendingRegistration pending = new PendingRegistration();
            pending.setId(challengeId);
            pending.setEmail("pending@example.com");
            pending.setPasswordHash("bcrypt-hash");
            pending.setExpiresAt(java.time.Instant.now().plusSeconds(3600));
            when(mongoTemplate.findOne(any(Query.class), eq(PendingRegistration.class))).thenReturn(pending);
            when(otpRateLimitService.reserveOtpIssuance(eq(OtpPurpose.REGISTRATION), eq("pending@example.com"), anyLong()))
                    .thenReturn(new OtpRateLimitService.ReservationResult(OtpRateLimitService.Status.COOLDOWN, 40L));

            String result = ownerService.resendRegistrationOtp(new ResendRegistrationOtpRequest("pending@example.com", challengeId));
            assertThat(result).isEqualTo(OwnerService.GENERIC_RESEND_MESSAGE);
            verify(emailService, never()).sendRegistrationOtpEmail(anyString(), anyString(), any());
            verify(mongoTemplate, never()).findAndModify(any(Query.class), any(Update.class), any(FindAndModifyOptions.class), eq(PendingRegistration.class));
        }

        @Test
        @DisplayName("Exceeding rolling hourly OTP limit returns uniform message and sends no email")
        void exceedingHourlyLimitThrows() {
            PendingRegistration pending = new PendingRegistration();
            pending.setId(challengeId);
            pending.setEmail("pending@example.com");
            pending.setPasswordHash("bcrypt-hash");
            pending.setExpiresAt(java.time.Instant.now().plusSeconds(3600));
            when(mongoTemplate.findOne(any(Query.class), eq(PendingRegistration.class))).thenReturn(pending);
            when(otpRateLimitService.reserveOtpIssuance(eq(OtpPurpose.REGISTRATION), eq("pending@example.com"), anyLong()))
                    .thenReturn(new OtpRateLimitService.ReservationResult(OtpRateLimitService.Status.HOURLY_LIMIT, 600L));

            String result = ownerService.resendRegistrationOtp(new ResendRegistrationOtpRequest("pending@example.com", challengeId));
            assertThat(result).isEqualTo(OwnerService.GENERIC_RESEND_MESSAGE);
            verify(emailService, never()).sendRegistrationOtpEmail(anyString(), anyString(), any());
        }

        @Test
        @DisplayName("Resend for already-existing owner returns uniform anti-enumeration message without sending email")
        void resendForVerifiedOwnerFails() {
            when(ownerRepository.existsByEmailIgnoreCase("verified@example.com")).thenReturn(true);

            String result = ownerService.resendRegistrationOtp(new ResendRegistrationOtpRequest("verified@example.com", challengeId));
            assertThat(result).isEqualTo(OwnerService.GENERIC_RESEND_MESSAGE);
            verify(emailService, never()).sendRegistrationOtpEmail(anyString(), anyString(), any());
        }
    }

    @Nested
    @DisplayName("Fix C & SPG-QA-003: OTP Verification and Refresh Recovery")
    class OtpVerificationTests {

        private final String challengeId = "abcdef0123456789abcdef0123456789";

        @Test
        @DisplayName("DTO accepts complete email + challengeId + 6-digit OTP + password payload")
        void verifyDtoAcceptsCompletePayload() {
            OwnerRegisterVerifyRequest request = new OwnerRegisterVerifyRequest(
                    "user@example.com", challengeId, "654321", "StrongPass!1");
            Set<ConstraintViolation<OwnerRegisterVerifyRequest>> violations = validator.validate(request);
            assertThat(violations).isEmpty();
        }

        @Test
        @DisplayName("DTO rejects verification missing challengeId or password or malformed OTP")
        void verifyDtoRejectsMalformedOtp() {
            OwnerRegisterVerifyRequest request = new OwnerRegisterVerifyRequest("user@example.com", "123");
            Set<ConstraintViolation<OwnerRegisterVerifyRequest>> violations = validator.validate(request);
            assertThat(violations).hasSizeGreaterThanOrEqualTo(3);
        }

        @Test
        @DisplayName("Correct OTP + matching password atomically consumes pending challenge and creates verified owner")
        void correctOtpVerifiesAccount() {
            OwnerRegisterRequest registerRequest = new OwnerRegisterRequest("Host", "host@example.com", "Password123", "9876543210", "");
            when(ownerRepository.existsByEmailIgnoreCase("host@example.com")).thenReturn(false);
            when(passwordEncoder.encode("Password123")).thenReturn("encodedPass");

            OwnerService.RegistrationResult regResult = ownerService.registerOwnerWithChallenge(registerRequest);

            ArgumentCaptor<PendingRegistration> pendingCaptor = ArgumentCaptor.forClass(PendingRegistration.class);
            verify(mongoTemplate).insert(pendingCaptor.capture());
            PendingRegistration pending = pendingCaptor.getValue();

            ArgumentCaptor<String> otpCaptor = ArgumentCaptor.forClass(String.class);
            verify(emailService).sendRegistrationOtpEmail(eq("host@example.com"), otpCaptor.capture(), eq("Host"));
            String generatedOtp = otpCaptor.getValue();

            when(mongoTemplate.findOne(any(Query.class), eq(PendingRegistration.class))).thenReturn(pending);
            when(passwordEncoder.matches("Password123", "encodedPass")).thenReturn(true);
            when(mongoTemplate.findAndRemove(any(Query.class), eq(PendingRegistration.class))).thenReturn(pending);
            when(mongoTemplate.insert(any(Owner.class))).thenAnswer(inv -> inv.getArgument(0));

            OwnerRegisterVerifyRequest verifyRequest = new OwnerRegisterVerifyRequest(
                    "host@example.com", regResult.challengeId(), generatedOtp, "Password123");
            String verifyResult = ownerService.verifyOwnerRegistration(verifyRequest);

            assertThat(verifyResult).isEqualTo("Email verified successfully. You can now log in.");
            verify(mongoTemplate).findAndRemove(any(Query.class), eq(PendingRegistration.class));
            verify(mongoTemplate).insert(any(Owner.class));
        }

        @Test
        @DisplayName("Incorrect OTP returns uniform failure message and increments pending attempts atomically")
        @SuppressWarnings("unchecked")
        void incorrectOtpFails() {
            PendingRegistration pending = new PendingRegistration();
            pending.setId(challengeId);
            pending.setEmail("host@example.com");
            pending.setPasswordHash("encodedPass");
            pending.setOtpHash(otpCryptoService.createEncodedChallengeHash(
                    OtpPurpose.REGISTRATION, challengeId, "host@example.com", "123456"));
            pending.setOtpExpiry(System.currentTimeMillis() + 600_000L);
            pending.setExpiresAt(java.time.Instant.now().plusSeconds(3600));
            when(mongoTemplate.findOne(any(Query.class), eq(PendingRegistration.class))).thenReturn(pending);
            when(passwordEncoder.matches("Password123", "encodedPass")).thenReturn(true);
            MongoCollection<Document> pendingCol = mock(MongoCollection.class);
            when(mongoTemplate.getCollection("pending_registrations")).thenReturn(pendingCol);
            when(pendingCol.findOneAndUpdate(any(Document.class), any(List.class), any(FindOneAndUpdateOptions.class)))
                    .thenReturn(new Document("otpAttempts", 1));

            OwnerRegisterVerifyRequest verifyRequest = new OwnerRegisterVerifyRequest(
                    "host@example.com", challengeId, "000000", "Password123");
            String result = ownerService.verifyOwnerRegistration(verifyRequest);

            assertThat(result).isEqualTo(OwnerService.GENERIC_VERIFY_REG_FAIL_MESSAGE);
            verify(pendingCol).findOneAndUpdate(any(Document.class), any(List.class), any(FindOneAndUpdateOptions.class));
            verify(mongoTemplate, never()).insert(any(Owner.class));
        }

        @Test
        @DisplayName("Expired OTP is invalidated atomically and returns uniform failure message")
        void expiredOtpRequiresReRegistration() {
            PendingRegistration pending = new PendingRegistration();
            pending.setId(challengeId);
            pending.setEmail("host@example.com");
            pending.setPasswordHash("encodedPass");
            pending.setOtpHash(otpCryptoService.createEncodedChallengeHash(
                    OtpPurpose.REGISTRATION, challengeId, "host@example.com", "123456"));
            pending.setOtpExpiry(System.currentTimeMillis() - 1000L);
            pending.setExpiresAt(java.time.Instant.now().plusSeconds(3600));
            when(mongoTemplate.findOne(any(Query.class), eq(PendingRegistration.class))).thenReturn(pending);

            OwnerRegisterVerifyRequest verifyRequest = new OwnerRegisterVerifyRequest(
                    "host@example.com", challengeId, "123456", "Password123");
            String result = ownerService.verifyOwnerRegistration(verifyRequest);

            assertThat(result).isEqualTo(OwnerService.GENERIC_VERIFY_REG_FAIL_MESSAGE);
            verify(mongoTemplate).findAndModify(any(Query.class), any(Update.class), any(FindAndModifyOptions.class), eq(PendingRegistration.class));
        }
    }

    @Nested
    @DisplayName("Fix D & SPG-QA-004: Email Delivery Reliability")
    class EmailReliabilityTests {

        @Test
        @DisplayName("Provider RestClientException during registration returns uniform generic message and does not insert pending record")
        void providerRestClientExceptionIsHandledGracefully() {
            doThrow(new RestClientException("Brevo API timeout"))
                    .when(emailService).sendRegistrationOtpEmail(anyString(), anyString(), any());

            OwnerRegisterRequest request = new OwnerRegisterRequest(
                    "Host", "host@example.com", "Password123", "9876543210", ""
            );
            when(ownerRepository.existsByEmailIgnoreCase("host@example.com")).thenReturn(false);

            String result = ownerService.registerOwner(request);
            assertThat(result).isEqualTo(OwnerService.GENERIC_REGISTER_MESSAGE);

            verify(ownerRepository, never()).save(any());
            verify(mongoTemplate, never()).insert(any(PendingRegistration.class));
            verify(mongoTemplate, never()).insert(any(Owner.class));
        }

        @Test
        @DisplayName("Provider MailSendException during registration returns uniform generic message and does not insert pending record")
        void mailSendExceptionIsHandledGracefully() {
            doThrow(new MailSendException("SMTP relay refused"))
                    .when(emailService).sendRegistrationOtpEmail(anyString(), anyString(), any());

            OwnerRegisterRequest request = new OwnerRegisterRequest(
                    "Host", "host@example.com", "Password123", "9876543210", ""
            );
            when(ownerRepository.existsByEmailIgnoreCase("host@example.com")).thenReturn(false);

            String result = ownerService.registerOwner(request);
            assertThat(result).isEqualTo(OwnerService.GENERIC_REGISTER_MESSAGE);

            verify(ownerRepository, never()).save(any());
            verify(mongoTemplate, never()).insert(any(PendingRegistration.class));
            verify(mongoTemplate, never()).insert(any(Owner.class));
        }
    }

    @Nested
    @DisplayName("Batch 2 Email Change: Pending Email Keeps Existing Account Active Until Verified")
    class ProfileEmailChangeTests {

        @AfterEach
        void clearSecurityContext() {
            SecurityContextHolder.clearContext();
        }

        private void authenticate(String email) {
            TestingAuthenticationToken auth = new TestingAuthenticationToken(email, "pw", "ROLE_OWNER");
            auth.setAuthenticated(true);
            SecurityContextHolder.getContext().setAuthentication(auth);
        }

        @Test
        @DisplayName("Changing email verifies currentPassword, sets pendingEmail, keeps existing email active, and sends OTP to new email")
        void emailChangeRevokesSessionAndRequiresReVerification() {
            Owner owner = new Owner();
            owner.setId("owner-1");
            owner.setName("Rahul Verma");
            owner.setEmail("old@example.com");
            owner.setPassword("hashed-pw");
            owner.setPhone("9876543210");
            owner.setWhatsappNumber("9876543210");
            owner.setEmailVerified(true);
            owner.setActive(true);
            owner.setTokenVersion(2L);

            authenticate("OLD@Example.com");
            when(ownerRepository.findByEmailIgnoreCase("old@example.com")).thenReturn(Optional.of(owner));
            when(ownerRepository.findByEmailIgnoreCase("new@example.com")).thenReturn(Optional.empty());
            when(adminRepository.existsByEmailIgnoreCase("new@example.com")).thenReturn(false);
            when(passwordEncoder.matches("CorrectPass!1", "hashed-pw")).thenReturn(true);
            when(mongoTemplate.findAndModify(any(Query.class), any(Update.class), any(FindAndModifyOptions.class), eq(Owner.class)))
                    .thenReturn(owner);

            UpdateOwnerProfileRequest request = new UpdateOwnerProfileRequest();
            request.setName("Rahul Verma");
            request.setEmail("NEW@Example.com");
            request.setPhone("9876543210");
            request.setWhatsappNumber("9876543210");
            request.setCurrentPassword("CorrectPass!1");

            String result = ownerService.updateMyProfile(request);

            assertThat(result).contains("current email stays active until verified");
            assertThat(owner.getEmail()).isEqualTo("old@example.com");
            assertThat(owner.isEmailVerified()).isTrue();
            assertThat(owner.isActive()).isTrue();
            assertThat(owner.getTokenVersion()).isEqualTo(2L);

            ArgumentCaptor<Update> updateCaptor = ArgumentCaptor.forClass(Update.class);
            verify(mongoTemplate).findAndModify(any(Query.class), updateCaptor.capture(), any(FindAndModifyOptions.class), eq(Owner.class));
            String updateJson = updateCaptor.getValue().getUpdateObject().toJson();
            assertThat(updateJson).contains("pendingEmail").contains("new@example.com").contains("emailChangeOtpHash");
            verify(emailService).sendRegistrationOtpEmail(eq("new@example.com"), anyString());
        }

        @Test
        @DisplayName("Changing email to another owner's email throws DuplicateKeyException (409)")
        void emailChangeToExistingOwnerEmailThrowsDuplicateKey() {
            Owner owner = new Owner();
            owner.setId("owner-1");
            owner.setEmail("old@example.com");
            owner.setPassword("hashed-pw");
            owner.setEmailVerified(true);
            owner.setActive(true);
            owner.setTokenVersion(1L);

            Owner otherOwner = new Owner();
            otherOwner.setId("owner-2");
            otherOwner.setEmail("taken@example.com");

            authenticate("old@example.com");
            when(ownerRepository.findByEmailIgnoreCase("old@example.com")).thenReturn(Optional.of(owner));
            when(ownerRepository.findByEmailIgnoreCase("taken@example.com")).thenReturn(Optional.of(otherOwner));
            when(adminRepository.existsByEmailIgnoreCase("taken@example.com")).thenReturn(false);
            when(passwordEncoder.matches("CorrectPass!1", "hashed-pw")).thenReturn(true);

            UpdateOwnerProfileRequest request = new UpdateOwnerProfileRequest();
            request.setName("Rahul Verma");
            request.setEmail("TAKEN@example.com");
            request.setPhone("9876543210");
            request.setWhatsappNumber("9876543210");
            request.setCurrentPassword("CorrectPass!1");

            assertThatThrownBy(() -> ownerService.updateMyProfile(request))
                    .isInstanceOf(DuplicateKeyException.class)
                    .hasMessage("Email already exists");
            verify(ownerRepository, never()).save(any());
            verify(emailService, never()).sendRegistrationOtpEmail(anyString(), anyString());
        }
    }
}
