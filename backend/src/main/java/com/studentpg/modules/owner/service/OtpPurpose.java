package com.studentpg.modules.owner.service;

/**
 * Domain-separated purposes for OTP generation, verification, and persistent rate limiting.
 */
public enum OtpPurpose {
    REGISTRATION,
    PASSWORD_RESET,
    EMAIL_CHANGE,
    EMAIL_CHANGE_PASSWORD_CHECK
}
