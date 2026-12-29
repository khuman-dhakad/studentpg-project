package com.studentpg.common.util;

/**
 * Utility for normalizing, validating, and masking 12-digit Indian Aadhaar numbers.
 * Never store or return raw Aadhaar numbers in public or unnecessary admin payloads.
 */
public final class AadhaarUtils {

    private AadhaarUtils() {
    }

    public static String normalize(String value) {
        if (value == null) {
            return "";
        }
        return value.replaceAll("[\\s-]", "").trim();
    }

    public static boolean isValid(String value) {
        return normalize(value).matches("^\\d{12}$");
    }

    public static String mask(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.matches("^XXXX-XXXX-\\d{4}$")) {
            return trimmed;
        }
        String digits = trimmed.replaceAll("\\D", "");
        if (digits.length() < 4) {
            return "XXXX-XXXX-XXXX";
        }
        String last4 = digits.substring(digits.length() - 4);
        return "XXXX-XXXX-" + last4;
    }
}
