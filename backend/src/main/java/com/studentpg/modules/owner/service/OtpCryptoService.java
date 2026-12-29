package com.studentpg.modules.owner.service;

import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Provides CSPRNG OTP generation, keyed domain-separated HMAC-SHA256 OTP binding,
 * strict encoded challenge parsing, and keyed HMAC identifiers for rate-limit storage.
 */
@Component
public class OtpCryptoService {

    private static final int MIN_SECRET_BYTES = 32;
    private static final int CHALLENGE_ID_BYTES = 16;
    private static final String HMAC_ALGORITHM = "HmacSHA256";
    private static final String ENCODED_PREFIX = "v2:";
    private static final Pattern ENCODED_V2_PATTERN = Pattern.compile("^v2:([0-9a-f]{32}):([0-9a-f]{64})$");
    private static final Pattern LEGACY_SHA256_PATTERN = Pattern.compile("^[0-9a-f]{64}$");

    private final SecureRandom secureRandom = new SecureRandom();
    private final byte[] otpHashSubkey;
    private final byte[] rateLimitIdSubkey;

    public OtpCryptoService(
            @Value("${app.otp.hmac-secret:}") String rawOtpSecret,
            @Value("${jwt.secret:}") String rawJwtSecret
    ) {
        if (rawOtpSecret == null || rawOtpSecret.isBlank()) {
            throw new IllegalStateException("OTP_HMAC_SECRET (app.otp.hmac-secret) must be configured.");
        }
        String trimmed = rawOtpSecret.trim();
        byte[] masterBytes = trimmed.getBytes(StandardCharsets.UTF_8);
        if (masterBytes.length < MIN_SECRET_BYTES) {
            throw new IllegalStateException("OTP_HMAC_SECRET must be at least 32 bytes.");
        }
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (lower.startsWith("change-me") || isLowEntropyRepeated(masterBytes)) {
            throw new IllegalStateException("OTP_HMAC_SECRET must use a strong randomly generated value.");
        }
        if (rawJwtSecret != null && !rawJwtSecret.isBlank()) {
            byte[] jwtBytes = rawJwtSecret.trim().getBytes(StandardCharsets.UTF_8);
            if (MessageDigest.isEqual(masterBytes, jwtBytes)) {
                throw new IllegalStateException("OTP_HMAC_SECRET must be distinct from JWT_SECRET.");
            }
        }
        this.otpHashSubkey = hmacSha256(masterBytes, "studentpg-otp-hash-subkey-v1".getBytes(StandardCharsets.UTF_8));
        this.rateLimitIdSubkey = hmacSha256(masterBytes, "studentpg-otp-ratelimit-id-subkey-v1".getBytes(StandardCharsets.UTF_8));
    }

    @PostConstruct
    void verifyInitialized() {
        if (otpHashSubkey.length != 32 || rateLimitIdSubkey.length != 32) {
            throw new IllegalStateException("OTP HMAC subkeys failed to initialize.");
        }
    }

    public String generateOtp() {
        int code = 100_000 + secureRandom.nextInt(900_000);
        return String.valueOf(code);
    }

    public String generateChallengeId() {
        byte[] bytes = new byte[CHALLENGE_ID_BYTES];
        secureRandom.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }

    public boolean isValidChallengeId(String challengeId) {
        return challengeId != null && challengeId.matches("^[0-9a-f]{32}$");
    }

    public boolean isEncodedV2ChallengeFormat(String storedHash) {
        return storedHash != null && ENCODED_V2_PATTERN.matcher(storedHash).matches();
    }

    /**
     * Strictly verifies a v2 HMAC-SHA256 challenge without allowing any legacy hash fallback.
     */
    public boolean verifyEncodedV2Otp(
            OtpPurpose purpose,
            String ownerOrChallengeId,
            String normalizedTargetEmail,
            String storedHash,
            String submittedOtp
    ) {
        if (purpose == null || purpose == OtpPurpose.EMAIL_CHANGE_PASSWORD_CHECK) {
            return false;
        }
        if (storedHash == null || !storedHash.startsWith(ENCODED_PREFIX)) {
            return false;
        }
        return verifyStoredOtp(purpose, ownerOrChallengeId, normalizedTargetEmail, storedHash, submittedOtp);
    }

    /**
     * Generates a fresh encoded OTP hash bound to purpose, owner ID, target email,
     * and a unique 128-bit challenge ID: {@code v2:<challengeIdHex>:<hmacSha256Hex>}.
     */
    public String createEncodedChallengeHash(
            OtpPurpose purpose,
            String ownerId,
            String normalizedTargetEmail,
            String otp
    ) {
        if (purpose == null || purpose == OtpPurpose.EMAIL_CHANGE_PASSWORD_CHECK) {
            throw new IllegalArgumentException("Unsupported OTP purpose.");
        }
        byte[] challengeBytes = new byte[CHALLENGE_ID_BYTES];
        secureRandom.nextBytes(challengeBytes);
        String challengeId = HexFormat.of().formatHex(challengeBytes);
        String macHex = computeChallengeMacHex(purpose, ownerId, normalizedTargetEmail, challengeId, otp);
        return ENCODED_PREFIX + challengeId + ":" + macHex;
    }

    /**
     * Constant-time verification supporting strictly parsed v2 HMAC-SHA256 challenges
     * and legacy 64-hex unsalted SHA-256 OTP hashes for in-flight migration safety.
     */
    public boolean verifyStoredOtp(
            OtpPurpose purpose,
            String ownerId,
            String normalizedTargetEmail,
            String storedHash,
            String submittedOtp
    ) {
        if (storedHash == null || storedHash.isBlank() || submittedOtp == null) {
            return false;
        }
        String trimmedOtp = submittedOtp.trim();
        if (!trimmedOtp.matches("^\\d{6}$")) {
            return false;
        }
        if (storedHash.startsWith(ENCODED_PREFIX)) {
            Matcher matcher = ENCODED_V2_PATTERN.matcher(storedHash);
            if (!matcher.matches()) {
                return false;
            }
            String challengeId = matcher.group(1);
            String expectedMacHex = matcher.group(2);
            String actualMacHex = computeChallengeMacHex(purpose, ownerId, normalizedTargetEmail, challengeId, trimmedOtp);
            return MessageDigest.isEqual(
                    expectedMacHex.getBytes(StandardCharsets.UTF_8),
                    actualMacHex.getBytes(StandardCharsets.UTF_8)
            );
        }
        if (LEGACY_SHA256_PATTERN.matcher(storedHash).matches()) {
            // Backward-compatible constant-time verification for pre-Batch-2 in-flight OTPs only.
            // Never allow email-change challenges to fall back to unbound legacy hashes.
            if (purpose == OtpPurpose.EMAIL_CHANGE) {
                return false;
            }
            String legacyActual = sha256Hex(trimmedOtp);
            return MessageDigest.isEqual(
                    storedHash.getBytes(StandardCharsets.UTF_8),
                    legacyActual.getBytes(StandardCharsets.UTF_8)
            );
        }
        return false;
    }

    public boolean isValidStoredChallengeFormat(String storedHash) {
        if (storedHash == null || storedHash.isBlank()) {
            return false;
        }
        return ENCODED_V2_PATTERN.matcher(storedHash).matches()
                || LEGACY_SHA256_PATTERN.matcher(storedHash).matches();
    }

    /**
     * Produces a non-reversible keyed identifier for {@code otp_rate_limits._id}.
     * Never exposes plaintext emails or raw owner IDs.
     */
    public String computeRateLimitId(OtpPurpose purpose, String normalizedIdentity) {
        if (purpose == null || normalizedIdentity == null || normalizedIdentity.isBlank()) {
            throw new IllegalArgumentException("Rate-limit purpose and identity are required.");
        }
        String payload = "rl-v1\0" + purpose.name() + "\0" + normalizedIdentity.trim().toLowerCase(Locale.ROOT);
        byte[] digest = hmacSha256(rateLimitIdSubkey, payload.getBytes(StandardCharsets.UTF_8));
        return purpose.name() + ":" + HexFormat.of().formatHex(digest);
    }

    private String computeChallengeMacHex(
            OtpPurpose purpose,
            String ownerId,
            String normalizedTargetEmail,
            String challengeId,
            String otp
    ) {
        String safeOwnerId = ownerId == null ? "" : ownerId.trim();
        String safeEmail = normalizedTargetEmail == null ? "" : normalizedTargetEmail.trim().toLowerCase(Locale.ROOT);
        String payload = "otp-v2\0"
                + purpose.name() + "\0"
                + safeOwnerId + "\0"
                + safeEmail + "\0"
                + challengeId + "\0"
                + otp;
        byte[] digest = hmacSha256(otpHashSubkey, payload.getBytes(StandardCharsets.UTF_8));
        return HexFormat.of().formatHex(digest);
    }

    private static byte[] hmacSha256(byte[] key, byte[] data) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(key, HMAC_ALGORITHM));
            return mac.doFinal(data);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("HMAC-SHA256 operation failed.", ex);
        }
    }

    private static String sha256Hex(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("SHA-256 algorithm is unavailable.", ex);
        }
    }

    private static boolean isLowEntropyRepeated(byte[] bytes) {
        byte first = bytes[0];
        for (byte b : bytes) {
            if (b != first) {
                return false;
            }
        }
        return true;
    }
}
