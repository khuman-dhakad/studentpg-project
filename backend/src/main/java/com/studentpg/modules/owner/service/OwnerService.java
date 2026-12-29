package com.studentpg.modules.owner.service;

import com.studentpg.infrastructure.cloudinary.CloudinaryService;
import com.studentpg.infrastructure.email.EmailService;
import com.studentpg.modules.owner.dto.request.ChangePasswordRequest;
import com.studentpg.modules.owner.dto.request.ForgotPasswordRequest;
import com.studentpg.modules.owner.dto.request.OwnerRegisterRequest;
import com.studentpg.modules.owner.dto.request.OwnerRegisterVerifyRequest;
import com.studentpg.modules.owner.dto.request.ResetPasswordRequest;
import com.studentpg.modules.owner.dto.request.UpdateOwnerProfileRequest;
import com.studentpg.modules.owner.dto.response.OwnerProfileResponse;
import com.studentpg.modules.owner.entity.Owner;
import com.studentpg.modules.admin.repository.AdminRepository;
import com.studentpg.modules.owner.entity.VerificationStatus;
import com.studentpg.modules.owner.dto.request.OwnerVerificationRequest;
import com.studentpg.modules.owner.repository.OwnerRepository;
import com.studentpg.security.jwt.JwtService;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.mail.MailException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.io.IOException;
import java.security.SecureRandom;
import java.util.Map;


import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.time.Instant;

 

@Service
public class OwnerService {
         

    private static final Logger logger =
            LoggerFactory.getLogger(OwnerService.class);

    private static final int MAX_LOGIN_ATTEMPTS = 5;
  

    private static final long LOGIN_LOCK_MILLIS =
            15 * 60 * 1000L;

    private static final long OTP_VALID_MILLIS =
            10 * 60 * 1000L;

    private static final long OTP_COOLDOWN_MILLIS =
            60 * 1000L;

    private static final int OTP_MAX_PER_HOUR = 5;
        private static final long MAX_VERIFICATION_DOCUMENT_BYTES = 5L * 1024 * 1024;

    private static final long OTP_WINDOW_MILLIS =
            60 * 60 * 1000L;

    private final OwnerRepository ownerRepository;
    private final AdminRepository adminRepository;
    private final JwtService jwtService;
    private final CloudinaryService cloudinaryService;
    private final EmailService emailService;

    private final PasswordEncoder passwordEncoder;
    private final MongoTemplate mongoTemplate;

    @Autowired
    public OwnerService(
            OwnerRepository ownerRepository,
            AdminRepository adminRepository,
            JwtService jwtService,
            CloudinaryService cloudinaryService,
            EmailService emailService,
            PasswordEncoder passwordEncoder,
            @Autowired(required = false) MongoTemplate mongoTemplate
    ) {
        this.ownerRepository = ownerRepository;
        this.adminRepository = adminRepository;
        this.jwtService = jwtService;
        this.cloudinaryService = cloudinaryService;
        this.emailService = emailService;
        this.passwordEncoder = passwordEncoder;
        this.mongoTemplate = mongoTemplate;
    }

    public OwnerService(
            OwnerRepository ownerRepository,
            AdminRepository adminRepository,
            JwtService jwtService,
            CloudinaryService cloudinaryService,
            EmailService emailService,
            PasswordEncoder passwordEncoder
    ) {
        this(ownerRepository, adminRepository, jwtService, cloudinaryService, emailService, passwordEncoder, null);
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

   public String registerOwner(
        OwnerRegisterRequest request
) {

    String email =
            normalizeEmail(request.getEmail());
            validatePassword(request.getPassword());    

    if (adminRepository.existsByEmailIgnoreCase(email)) {
        throw new IllegalStateException("Email already exists");
    }

    Owner existingOwner = ownerRepository.findByEmailIgnoreCase(email).orElse(null);
    if (existingOwner != null && existingOwner.isEmailVerified()) {
        throw new IllegalStateException("Email already exists");
    }

    long now = System.currentTimeMillis();
    String otp = generateOtp();
    String otpHash = hashOtp(otp);

    Owner owner = existingOwner != null ? existingOwner : new Owner();

    owner.setName(
            request.getName().trim()
    );

    owner.setEmail(email);

    if (request.getPhone() != null && !request.getPhone().isBlank()) {
        owner.setPhone(request.getPhone().trim());
    } else if (existingOwner == null) {
        owner.setPhone(null);
    }

    if (request.getWhatsappNumber() != null
            && !request.getWhatsappNumber().isBlank()) {

        owner.setWhatsappNumber(
                request.getWhatsappNumber().trim()
        );
    }

    owner.setPassword(
            passwordEncoder.encode(
                    request.getPassword()
            )
    );

    owner.setRole("OWNER");
    owner.setActive(false);
    owner.setEmailVerified(false);
    owner.setRegistrationOtpHash(otpHash);
    owner.setRegistrationOtpExpiry(now + OTP_VALID_MILLIS);

    try {
        emailService.sendRegistrationOtpEmail(email, otp);
    } catch (Exception ex) {
        logger.error("Registration OTP send failed for owner {}. Error: {}", email, ex.getMessage(), ex);
        throw new IllegalStateException("Unable to send verification OTP email. Please try again in a moment.", ex);
    }

    owner.setLastOtpSentAt(now);
    if (owner.getOtpWindowStart() == null || now - owner.getOtpWindowStart() >= OTP_WINDOW_MILLIS) {
        owner.setOtpWindowStart(now);
        owner.setOtpRequestCount(1);
    } else {
        owner.setOtpRequestCount(owner.getOtpRequestCount() + 1);
    }

    ownerRepository.save(owner);

    return "Verification code sent to your email. Please verify before logging in.";
}

    public String resendRegistrationOtp(String rawEmail) {
        if (rawEmail == null || rawEmail.isBlank()) {
            throw new IllegalArgumentException("Email is required");
        }
        String email = normalizeEmail(rawEmail);
        Owner owner = ownerRepository.findByEmailIgnoreCase(email).orElse(null);
        if (owner == null) {
            return "If an unverified account exists with this email, a new verification code has been sent.";
        }
        if (owner.isEmailVerified()) {
            throw new IllegalStateException("Email is already verified. Please log in.");
        }

        long now = System.currentTimeMillis();
        if (owner.getLastOtpSentAt() != null && now - owner.getLastOtpSentAt() < OTP_COOLDOWN_MILLIS) {
            long secondsLeft = (OTP_COOLDOWN_MILLIS - (now - owner.getLastOtpSentAt())) / 1000 + 1;
            throw new IllegalStateException("Please wait " + secondsLeft + " second(s) before requesting another code.");
        }

        if (owner.getOtpWindowStart() == null || now - owner.getOtpWindowStart() >= OTP_WINDOW_MILLIS) {
            owner.setOtpWindowStart(now);
            owner.setOtpRequestCount(0);
        }

        if (owner.getOtpRequestCount() >= OTP_MAX_PER_HOUR) {
            throw new IllegalStateException("Too many OTP requests. Please try again later.");
        }

        String otp = generateOtp();
        String otpHash = hashOtp(otp);

        try {
            emailService.sendRegistrationOtpEmail(email, otp);
        } catch (Exception ex) {
            logger.error("Registration OTP resend failed for owner {}. Error: {}", email, ex.getMessage(), ex);
            throw new IllegalStateException("Unable to send verification OTP email. Please try again in a moment.", ex);
        }

        owner.setRegistrationOtpHash(otpHash);
        owner.setRegistrationOtpExpiry(now + OTP_VALID_MILLIS);
        owner.setLastOtpSentAt(now);
        owner.setOtpRequestCount(owner.getOtpRequestCount() + 1);
        ownerRepository.save(owner);

        return "A new verification code has been sent to your email.";
    }

    public String verifyOwnerRegistration(OwnerRegisterVerifyRequest request) {
        String email = normalizeEmail(request.getEmail());
        String otp = request.getOtp() == null ? "" : request.getOtp().trim();

        Owner owner = ownerRepository.findByEmailIgnoreCase(email).orElse(null);
        if (owner == null) {
            return "Invalid verification request.";
        }

        if (owner.getRegistrationOtpHash() == null || owner.getRegistrationOtpExpiry() == null) {
            return "Verification code not found. Please register again.";
        }

        if (System.currentTimeMillis() > owner.getRegistrationOtpExpiry()) {
            owner.setRegistrationOtpHash(null);
            owner.setRegistrationOtpExpiry(null);
            owner.setActive(false);
            ownerRepository.save(owner);
            return "Verification code expired. Please register again.";
        }

        if (!owner.getRegistrationOtpHash().equals(hashOtp(otp))) {
            return "Incorrect verification code.";
        }

        owner.setEmailVerified(true);
        owner.setActive(true);
        owner.setRegistrationOtpHash(null);
        owner.setRegistrationOtpExpiry(null);
        ownerRepository.save(owner);

        return "Email verified successfully. You can now log in.";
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
                                owner.getVerificationRejectionReason()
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

        Owner owner =
                getLoggedInOwner();

        String newEmail =
                normalizeEmail(request.getEmail());
        boolean emailChanged = !newEmail.equalsIgnoreCase(owner.getEmail());

        if (emailChanged && adminRepository.existsByEmailIgnoreCase(newEmail)) {
            throw new DuplicateKeyException("Email already exists");
        }

        Owner existingOwner =
                ownerRepository.findByEmailIgnoreCase(newEmail).orElse(null);

        if (existingOwner != null
                && !existingOwner.getId()
                .equals(owner.getId())) {
            throw new DuplicateKeyException("Email already exists");
        }

        if (emailChanged) {
            long now = System.currentTimeMillis();
            String otp = generateOtp();
            String otpHash = hashOtp(otp);

            try {
                emailService.sendRegistrationOtpEmail(newEmail, otp);
            } catch (Exception ex) {
                logger.error("Email change OTP send failed for owner {} -> {}. Error: {}",
                        owner.getId(), newEmail, ex.getMessage(), ex);
                throw new IllegalStateException(
                        "Unable to send verification OTP email. Please try again in a moment.",
                        ex
                );
            }

            owner.setEmail(newEmail);
            owner.setEmailVerified(false);
            owner.setActive(false);
            owner.setTokenVersion(owner.getTokenVersion() + 1);
            owner.setRegistrationOtpHash(otpHash);
            owner.setRegistrationOtpExpiry(now + OTP_VALID_MILLIS);
            owner.setLastOtpSentAt(now);
            if (owner.getOtpWindowStart() == null || now - owner.getOtpWindowStart() >= OTP_WINDOW_MILLIS) {
                owner.setOtpWindowStart(now);
                owner.setOtpRequestCount(1);
            } else {
                owner.setOtpRequestCount(owner.getOtpRequestCount() + 1);
            }
        } else {
            owner.setEmail(newEmail);
        }

        owner.setName(
                request.getName().trim()
        );

        owner.setPhone(
                request.getPhone().trim()
        );
        owner.setWhatsappNumber(
                request.getWhatsappNumber() == null
                        ? null
                        : request.getWhatsappNumber().trim()
        );

        ownerRepository.save(owner);

        if (emailChanged) {
            return "Profile updated. Please verify your new email address and log in again.";
        }
        return "Profile updated successfully";
    }

    // =========================================================
    // CHANGE PASSWORD
    // =========================================================

    public String changePassword(
            ChangePasswordRequest request
    ) {

        Owner owner =
                getLoggedInOwner();

        if (!passwordEncoder.matches(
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
        owner.setPassword(
                passwordEncoder.encode(
                        request.getNewPassword()
                )
        );
        owner.setTokenVersion(owner.getTokenVersion() + 1);

        ownerRepository.save(owner);

        return "Password changed successfully";
    }

    // =========================================================
    // FORGOT PASSWORD
    // =========================================================

  public String forgotPassword(
        ForgotPasswordRequest request
) {

    String email =
            normalizeEmail(request.getEmail());

    Owner owner =
            ownerRepository.findByEmailIgnoreCase(email)
                    .orElse(null);

    if (owner == null) {

        return "If an account exists with this email, a reset code has been sent.";
    }

    long now =
            System.currentTimeMillis();

    // Cooldown check
    if (owner.getLastOtpSentAt() != null
            && now - owner.getLastOtpSentAt()
            < OTP_COOLDOWN_MILLIS) {

        return "Please wait before requesting another code.";
    }

    // Reset hourly window
    if (owner.getOtpWindowStart() == null
            || now - owner.getOtpWindowStart()
            >= OTP_WINDOW_MILLIS) {

        owner.setOtpWindowStart(now);
        owner.setOtpRequestCount(0);
    }

    // Hourly limit
    if (owner.getOtpRequestCount()
            >= OTP_MAX_PER_HOUR) {

        return "Too many reset requests. Please try again later.";
    }

    String otp =
            generateOtp();

    String otpHash =
            hashOtp(otp);

    try {

        logger.info(
                "Attempting to send OTP email to {}",
                email
        );

        // Send email first
        emailService.sendOtpEmail(
                email,
                otp
        );

        logger.info(
                "OTP email sent successfully to {}",
                email
        );

        // Save OTP only after successful email sending
        owner.setResetOtpHash(otpHash);
        owner.setResetOtpExpiry(
                now + OTP_VALID_MILLIS
        );
        owner.setResetOtpAttempts(0);
        owner.setLastOtpSentAt(now);
        owner.setOtpRequestCount(
                owner.getOtpRequestCount() + 1
        );

        ownerRepository.save(owner);

        logger.info(
                "OTP hash saved successfully in database for {}",
                email
        );

    } catch (Exception ex) {

        logger.error(
                "OTP process failed for owner {}. Error: {}",
                email,
                ex.getMessage(),
                ex
        );

        throw new IllegalStateException(
                "Unable to send OTP email. Please try again in a moment.",
                ex
        );
    }

    return "If an account exists with this email, a reset code has been sent.";
}// =========================================================
    // RESET PASSWORD
    // =========================================================

    public String resetPassword(
            ResetPasswordRequest request
    ) {

        String email =
                normalizeEmail(request.getEmail());

        Owner owner =
                ownerRepository.findByEmailIgnoreCase(email).orElse(null);

        if (owner == null) {
            return "Invalid password reset request.";
        }

        if (owner.getResetOtpHash() == null) {
            return "Invalid password reset request.";
        }

        if (owner.getResetOtpExpiry() == null
                || System.currentTimeMillis()
                > owner.getResetOtpExpiry()) {
            return "Reset code expired. Please request a new one.";
        }

        if (owner.getResetOtpAttempts() >= 5) {
            return "Too many incorrect attempts. Please request a new code.";
        }

        String submittedOtp =
                request.getOtp() == null
                        ? ""
                        : request.getOtp().trim();

        String submittedOtpHash =
                hashOtp(submittedOtp);

        boolean otpMatches =
                owner.getResetOtpHash().equals(submittedOtpHash);

        if (!otpMatches) {
            owner.setResetOtpAttempts(owner.getResetOtpAttempts() + 1);
            ownerRepository.save(owner);
            return "Incorrect reset code.";
        }
        validatePassword(request.getNewPassword());

        owner.setPassword(
                passwordEncoder.encode(
                        request.getNewPassword()
                )
        );

        owner.setResetOtpHash(null);
        owner.setResetOtpExpiry(null);
        owner.setResetOtpAttempts(0);

        owner.setFailedLoginAttempts(0);
        owner.setLockedUntil(null);
        owner.setTokenVersion(owner.getTokenVersion() + 1);

        ownerRepository.save(owner);
        logger.info("Password reset successfully for owner: {}", email);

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

        // Upload new image first
        Map<String, String> uploadedImage =
                cloudinaryService.uploadProfileImage(
                        image
                );

        String oldPublicId =
                owner.getProfileImagePublicId();

        owner.setProfileImageUrl(
                uploadedImage.get("url")
        );

        owner.setProfileImagePublicId(
                uploadedImage.get("publicId")
        );

        ownerRepository.save(owner);

        // Delete old image only after successful new upload
        if (oldPublicId != null
                && !oldPublicId.isBlank()) {

            try {

                cloudinaryService.deleteImage(
                        oldPublicId
                );

            } catch (Exception ex) {

    logger.warn(
            "Old profile image could not be deleted",
            ex
    );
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

        String publicId =
                owner.getProfileImagePublicId();

        if (publicId == null
                || publicId.isBlank()) {

            return "Profile image not found.";
        }

        cloudinaryService.deleteImage(
                publicId
        );

        owner.setProfileImageUrl(null);
        owner.setProfileImagePublicId(null);

        ownerRepository.save(owner);

        return "Profile image deleted successfully.";
    }

    // =========================================================
    // OTP GENERATOR
    // =========================================================

    private String generateOtp() {

        SecureRandom random =
                new SecureRandom();

        int otp =
                100000
                        + random.nextInt(900000);

        return String.valueOf(otp);
    }

    private String hashOtp(String otp) {
    try {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");

        byte[] hash = digest.digest(
                otp.getBytes(StandardCharsets.UTF_8)
        );

        return HexFormat.of().formatHex(hash);

    } catch (NoSuchAlgorithmException e) {
        throw new IllegalStateException(
                "SHA-256 algorithm is not available",
                e
        );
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
