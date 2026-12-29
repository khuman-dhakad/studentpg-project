package com.studentpg.modules.admin.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

public record RejectOwnerVerificationRequest(
        @NotBlank String reason,
        @NotBlank(message = "Expected document reference is required.")
        @Pattern(regexp = "^[0-9a-f]{64}$", message = "Invalid document reference.")
        String expectedDocumentRef
) {}