package com.studentpg.modules.owner.dto.response;

/**
 * Uniform anti-enumeration response returned by owner registration.
 * Always includes a random opaque 32-hex {@code challengeId} regardless of email eligibility
 * so callers cannot distinguish new, existing, admin, rate-limited, or mail-failed emails.
 */
public class RegistrationResponse extends MessageResponse {

    private String challengeId;

    public RegistrationResponse() {
    }

    public RegistrationResponse(boolean success, String message, String challengeId) {
        super(success, message);
        this.challengeId = challengeId;
    }

    public String getChallengeId() {
        return challengeId;
    }

    public void setChallengeId(String challengeId) {
        this.challengeId = challengeId;
    }
}
