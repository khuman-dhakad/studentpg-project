package com.studentpg.common.util;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.regex.Pattern;

/**
 * Computes an opaque, non-reversible document identity for admin KYC review binding.
 * Never exposes raw Cloudinary public IDs, document URLs, or Aadhaar numbers.
 */
public final class VerificationDocumentRef {

    private static final Pattern HEX_SHA256_PATTERN = Pattern.compile("^[0-9a-f]{64}$");

    private VerificationDocumentRef() {
    }

    public static String compute(String ownerId, String publicId, Instant submittedAt) {
        String normalizedOwnerId = ownerId == null ? "" : ownerId.trim();
        String normalizedPublicId = publicId == null ? "" : publicId;
        String normalizedSubmittedAt = submittedAt == null
                ? ""
                : submittedAt.truncatedTo(ChronoUnit.MILLIS).toString();
        String payload = "kyc-doc-v1\0" + normalizedOwnerId + "\0" + normalizedPublicId + "\0" + normalizedSubmittedAt;
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(payload.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm is unavailable.", ex);
        }
    }

    public static boolean isValidFormat(String documentRef) {
        return documentRef != null && HEX_SHA256_PATTERN.matcher(documentRef).matches();
    }

    public static boolean matches(String expectedDocumentRef, String actualDocumentRef) {
        if (!isValidFormat(expectedDocumentRef) || !isValidFormat(actualDocumentRef)) {
            return false;
        }
        return MessageDigest.isEqual(
                expectedDocumentRef.getBytes(StandardCharsets.UTF_8),
                actualDocumentRef.getBytes(StandardCharsets.UTF_8)
        );
    }
}
