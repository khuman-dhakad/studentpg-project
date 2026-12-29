package com.studentpg.modules.owner.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class OwnerVerificationRequest {

    @NotBlank
    @Size(max = 100)
    private String legalName;

    @NotBlank
    @Pattern(regexp = "AADHAAR", message = "Only Aadhaar verification is supported")
    private String documentType;

    @NotBlank
    @Size(min = 12, max = 16)
    @Pattern(regexp = "[0-9 -]+", message = "Aadhaar number must contain 12 digits")
    private String documentNumber;
}