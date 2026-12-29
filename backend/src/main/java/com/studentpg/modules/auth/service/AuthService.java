package com.studentpg.modules.auth.service;


import com.studentpg.modules.admin.entity.Admin;
import com.studentpg.modules.admin.repository.AdminRepository;

import com.studentpg.modules.auth.dto.request.LoginRequest;
import com.studentpg.modules.auth.dto.response.AuthLoginResult;

import com.studentpg.modules.owner.entity.Owner;
import com.studentpg.modules.owner.repository.OwnerRepository;
import com.studentpg.modules.owner.dto.response.OwnerProfileResponse;

import com.studentpg.security.jwt.JwtService;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.security.authentication.BadCredentialsException;

import org.springframework.security.crypto.password.PasswordEncoder;

import org.springframework.stereotype.Service;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;


@Service
public class AuthService {

    private static final Logger logger = LoggerFactory.getLogger(AuthService.class);

    private final AdminRepository adminRepository;
    private final OwnerRepository ownerRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final MongoTemplate mongoTemplate;

    @Autowired
    public AuthService(
            AdminRepository adminRepository,
            OwnerRepository ownerRepository,
            PasswordEncoder passwordEncoder,
            JwtService jwtService,
            @Autowired(required = false) MongoTemplate mongoTemplate
    ) {
        this.adminRepository = adminRepository;
        this.ownerRepository = ownerRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.mongoTemplate = mongoTemplate;
    }

    public AuthService(
            AdminRepository adminRepository,
            OwnerRepository ownerRepository,
            PasswordEncoder passwordEncoder,
            JwtService jwtService
    ) {
        this(adminRepository, ownerRepository, passwordEncoder, jwtService, null);
    }

    public AuthLoginResult login(LoginRequest request) {
        if (request == null || request.getEmail() == null || request.getPassword() == null) {
            throw new BadCredentialsException("Invalid email or password");
        }

        String email = request.getEmail().trim().toLowerCase();
        String password = request.getPassword();

        if (email.isBlank() || password.isBlank()) {
            throw new BadCredentialsException("Invalid email or password");
        }

        long now = System.currentTimeMillis();

        Admin admin = adminRepository.findByEmailIgnoreCase(email).orElse(null);
        if (admin != null) {
            if (!admin.isActive()) {
                throw new BadCredentialsException("Invalid email or password");
            }

            if (admin.getLockedUntil() != null && now < admin.getLockedUntil()) {
                throw new BadCredentialsException("Invalid email or password");
            }

            if (!passwordEncoder.matches(password, admin.getPassword())) {
                int failedAttempts = admin.getFailedLoginAttempts() + 1;
                Long nextLockedUntil = admin.getLockedUntil();
                if (failedAttempts >= 5) {
                    nextLockedUntil = now + (15 * 60 * 1000L);
                    failedAttempts = 0;
                }
                updateLoginLockState(admin.getId(), admin.getPassword(), null, failedAttempts, nextLockedUntil, Admin.class, false);
                throw new BadCredentialsException("Invalid email or password");
            }

            if (!updateLoginLockState(admin.getId(), admin.getPassword(), null, 0, null, Admin.class, true)) {
                throw new BadCredentialsException("Invalid email or password");
            }

            String normalizedEmail = admin.getEmail().trim().toLowerCase();
            String accessToken = jwtService.generateToken(normalizedEmail, 0L);
            logger.info("Admin login successful for id {}", admin.getId());
            return new AuthLoginResult(accessToken, normalizedEmail, "ADMIN");
        }

        Owner owner = ownerRepository.findByEmailIgnoreCase(email).orElse(null);
        if (owner == null) {
            throw new BadCredentialsException("Invalid email or password");
        }

        if (owner.getLockedUntil() != null && now < owner.getLockedUntil()) {
            throw new BadCredentialsException("Invalid email or password");
        }

        if (!owner.isActive() || !owner.isEmailVerified()) {
            throw new BadCredentialsException("Please verify your email before logging in.");
        }

        if (!passwordEncoder.matches(password, owner.getPassword())) {
            int failedAttempts = owner.getFailedLoginAttempts() + 1;
            Long nextLockedUntil = owner.getLockedUntil();
            if (failedAttempts >= 5) {
                nextLockedUntil = now + (15 * 60 * 1000L);
                failedAttempts = 0;
            }
            updateLoginLockState(owner.getId(), owner.getPassword(), owner.getTokenVersion(), failedAttempts, nextLockedUntil, Owner.class, false);
            throw new BadCredentialsException("Invalid email or password");
        }

        if (!updateLoginLockState(owner.getId(), owner.getPassword(), owner.getTokenVersion(), 0, null, Owner.class, true)) {
            // Account password, active flag, email verification, or tokenVersion changed during BCrypt check.
            throw new BadCredentialsException("Invalid email or password");
        }

        String normalizedEmail = owner.getEmail().trim().toLowerCase();
        String accessToken = jwtService.generateToken(normalizedEmail, owner.getTokenVersion());
        logger.info("Owner login successful for id {}", owner.getId());
        return new AuthLoginResult(accessToken, normalizedEmail, "OWNER");
    }

    private boolean updateLoginLockState(
            String id,
            String expectedPasswordHash,
            Long expectedTokenVersion,
            int failedAttempts,
            Long lockedUntil,
            Class<?> entityClass,
            boolean requireVerifiedAndActive
    ) {
        if (mongoTemplate == null || id == null || id.isBlank()) {
            logger.warn("Skipping login lock-state update because persistence template is unavailable");
            return !requireVerifiedAndActive;
        }
        Criteria guard = Criteria.where("_id").is(id).and("password").is(expectedPasswordHash);
        if (requireVerifiedAndActive) {
            guard = guard.and("active").is(true);
            if (entityClass == Owner.class) {
                guard = guard.and("emailVerified").is(true);
            }
        }
        Criteria finalCriteria = guard;
        if (expectedTokenVersion != null) {
            Criteria tvCriteria = expectedTokenVersion == 0L
                    ? new Criteria().orOperator(
                            Criteria.where("tokenVersion").is(0L),
                            Criteria.where("tokenVersion").is(null)
                    )
                    : Criteria.where("tokenVersion").is(expectedTokenVersion);
            finalCriteria = new Criteria().andOperator(guard, tvCriteria);
        }
        Update update = new Update().set("failedLoginAttempts", failedAttempts);
        if (lockedUntil == null) {
            update.unset("lockedUntil");
        } else {
            update.set("lockedUntil", lockedUntil);
        }
        com.mongodb.client.result.UpdateResult result =
                mongoTemplate.updateFirst(Query.query(finalCriteria), update, entityClass);
        return result != null && result.getMatchedCount() > 0;
    }

    public OwnerProfileResponse getOwnerProfile(String email) {
        if (email == null || email.isBlank()) {
            return null;
        }

        Owner owner = ownerRepository.findByEmailIgnoreCase(email.trim()).orElse(null);
        if (owner == null) {
            return null;
        }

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
}
