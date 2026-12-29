package com.studentpg.modules.owner.dto.request;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

@JsonIgnoreProperties(ignoreUnknown = true)
public class ResendRegistrationOtpRequest {

    @NotBlank(message = "Email is required")
    @Email(message = "Invalid email format")
    @Size(max = 254, message = "Email must not exceed 254 characters")
    private String email;

    @NotBlank(message = "Registration challenge ID is required")
    @Pattern(regexp = "^[0-9a-f]{32}$", message = "Invalid registration challenge ID")
    private String challengeId;

    public ResendRegistrationOtpRequest() {}

    public ResendRegistrationOtpRequest(String email) {
        this.email = email;
    }

    public ResendRegistrationOtpRequest(String email, String challengeId) {
        this.email = email;
        this.challengeId = challengeId;
    }

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }

    public String getChallengeId() {
        return challengeId;
    }

    public void setChallengeId(String challengeId) {
        this.challengeId = challengeId;
    }
}
