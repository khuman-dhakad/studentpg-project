package com.studentpg.modules.owner.controller;

import com.studentpg.modules.owner.dto.request.ChangePasswordRequest;
import com.studentpg.modules.owner.dto.request.ForgotPasswordRequest;
import com.studentpg.modules.owner.dto.request.OwnerRegisterRequest;
import com.studentpg.modules.owner.dto.request.OwnerRegisterVerifyRequest;
import com.studentpg.modules.owner.dto.request.ResetPasswordRequest;
import com.studentpg.modules.owner.dto.request.UpdateOwnerProfileRequest;
import com.studentpg.modules.owner.dto.request.OwnerVerificationRequest;
import com.studentpg.modules.owner.dto.request.VerifyEmailChangeRequest;

import com.studentpg.modules.owner.dto.response.MessageResponse;
import com.studentpg.modules.owner.dto.response.OwnerProfileResponse;
import com.studentpg.modules.owner.dto.response.RegistrationResponse;

import com.studentpg.modules.owner.entity.Owner;
import com.studentpg.modules.owner.service.OwnerService;
import com.studentpg.security.jwt.JwtService;

import jakarta.validation.Valid;

import lombok.RequiredArgsConstructor;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.Duration;


@RestController
@RequestMapping("/api/owners")
@RequiredArgsConstructor
public class OwnerController {

    private static final String ACCESS_TOKEN_COOKIE = "access_token";

    private final OwnerService ownerService;
    private final JwtService jwtService;

    @Value("${app.cookie.secure:false}")
    private boolean secureCookie;

    @Value("${app.cookie.domain:}")
    private String cookieDomain;

    @Value("${app.cookie.same-site:Lax}")
    private String sameSite;

    @Value("${jwt.expiration}")
    private long jwtExpiration;


    @PostMapping("/register")
    public ResponseEntity<RegistrationResponse> registerOwner(
            @Valid @RequestBody OwnerRegisterRequest request
    ) {
        OwnerService.RegistrationResult result = ownerService.registerOwnerWithChallenge(request);
        return ResponseEntity.status(org.springframework.http.HttpStatus.CREATED)
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(new RegistrationResponse(true, result.message(), result.challengeId()));
    }

    @PostMapping("/verify-registration")
    public ResponseEntity<MessageResponse> verifyRegistration(
            @Valid @RequestBody OwnerRegisterVerifyRequest request
    ) {
        OwnerService.VerificationResult result = ownerService.verifyOwnerRegistrationResult(request);
        if (!result.success() || result.createdOwner() == null) {
            return ResponseEntity.badRequest()
                    .header(HttpHeaders.CACHE_CONTROL, "no-store")
                    .body(new MessageResponse(false, result.message()));
        }

        // Issue session strictly for the exact Owner created by the committed transaction.
        Owner owner = result.createdOwner();
        String accessToken = jwtService.generateToken(owner.getEmail(), owner.getTokenVersion());
        ResponseCookie.ResponseCookieBuilder cookieBuilder = ResponseCookie.from(ACCESS_TOKEN_COOKIE, accessToken)
                .httpOnly(true)
                .secure(secureCookie)
                .sameSite(sameSite)
                .path("/")
                .maxAge(Duration.ofMillis(jwtExpiration));

        if (cookieDomain != null && !cookieDomain.isBlank()) {
            cookieBuilder.domain(cookieDomain);
        }

        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, cookieBuilder.build().toString())
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header(HttpHeaders.PRAGMA, "no-cache")
                .body(new MessageResponse(true, "Email verified successfully. Redirecting to your dashboard."));
    }

    @PostMapping("/resend-registration-otp")
    public ResponseEntity<MessageResponse> resendRegistrationOtp(
            @Valid @RequestBody com.studentpg.modules.owner.dto.request.ResendRegistrationOtpRequest request
    ) {
        String message = ownerService.resendRegistrationOtp(request);
        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(new MessageResponse(true, message));
    }


    @GetMapping("/profile")
    public OwnerProfileResponse getMyProfile() {

        return ownerService.getMyProfile();

    }


   @PutMapping("/profile")
public ResponseEntity<MessageResponse> updateMyProfile(
        @Valid
        @RequestBody
        UpdateOwnerProfileRequest request
) {

    String message = ownerService.updateMyProfile(request);

    return ResponseEntity.ok(
            new MessageResponse(true, message)
    );
}

    


@PostMapping("/verify-email-change")
public ResponseEntity<MessageResponse> verifyEmailChange(
        @Valid @RequestBody VerifyEmailChangeRequest request
) {
    String message = ownerService.verifyEmailChange(request);
    boolean success = OwnerService.EMAIL_CHANGE_VERIFIED_MESSAGE.equals(message);
    if (!success) {
        return ResponseEntity.badRequest().body(new MessageResponse(false, message));
    }

    ResponseCookie.ResponseCookieBuilder expiredCookie = ResponseCookie.from(ACCESS_TOKEN_COOKIE, "")
            .httpOnly(true)
            .secure(secureCookie)
            .sameSite(sameSite)
            .path("/")
            .maxAge(0);
    if (cookieDomain != null && !cookieDomain.isBlank()) {
        expiredCookie.domain(cookieDomain);
    }

    return ResponseEntity.ok()
            .header(HttpHeaders.SET_COOKIE, expiredCookie.build().toString())
            .header(HttpHeaders.CACHE_CONTROL, "no-store")
            .header(HttpHeaders.PRAGMA, "no-cache")
            .body(new MessageResponse(true, message));
}

    @PutMapping("/change-password")
public ResponseEntity<MessageResponse> changePassword(
        @Valid
        @RequestBody
        ChangePasswordRequest request
) {

    String message = ownerService.changePassword(request);

    return ResponseEntity.ok(
            new MessageResponse(true, message)
    );
}


    @PostMapping({

            "/forgot-password",

            "/send-otp",

            "/request-otp"

    })

    public MessageResponse forgotPassword(

            @Valid

            @RequestBody

            ForgotPasswordRequest request

    ) {


        String message =

                ownerService.forgotPassword(

                        request

                );


        return new MessageResponse(

                true,

                message

        );

    }


    @PostMapping("/reset-password")
    public ResponseEntity<MessageResponse> resetPassword(
            @Valid @RequestBody ResetPasswordRequest request
    ) {
        String message = ownerService.resetPassword(request);
        boolean success = "Password reset successfully.".equals(message);
        if (!success) {
            return ResponseEntity.badRequest()
                    .header(HttpHeaders.CACHE_CONTROL, "no-store")
                    .body(new MessageResponse(false, message));
        }
        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(new MessageResponse(true, message));
    }


    @PostMapping(
        value = "/profile-image",
        consumes = MediaType.MULTIPART_FORM_DATA_VALUE
)
public ResponseEntity<MessageResponse> uploadProfileImage(
        @RequestParam("image")
        MultipartFile image
) throws IOException {

    String message = ownerService.uploadProfileImage(image);

    return ResponseEntity.ok(
            new MessageResponse(true, message)
    );
}


    @DeleteMapping("/profile-image")
public ResponseEntity<MessageResponse> deleteProfileImage()
        throws IOException {

    String message = ownerService.deleteProfileImage();

    return ResponseEntity.ok(
            new MessageResponse(true, message)
    );
}

    @PostMapping(value = "/verification", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<MessageResponse> submitVerification(
            @Valid @RequestPart("verification") OwnerVerificationRequest request,
            @RequestPart("document") MultipartFile document
    ) throws IOException {
        return ResponseEntity.ok(new MessageResponse(true,
                ownerService.submitVerification(request, document)));
    }

}