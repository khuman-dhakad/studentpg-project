package com.studentpg.modules.admin.controller;

import com.studentpg.modules.admin.dto.request.ApproveOwnerVerificationRequest;
import com.studentpg.modules.admin.dto.request.RejectOwnerVerificationRequest;
import com.studentpg.modules.admin.dto.response.OwnerVerificationAdminResponse;
import com.studentpg.modules.admin.service.AdminService;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin/owner-verifications")
@PreAuthorize("hasRole('ADMIN')")
public class OwnerVerificationAdminController {

    private final AdminService adminService;

    public OwnerVerificationAdminController(AdminService adminService) {
        this.adminService = adminService;
    }

    @GetMapping
    public ResponseEntity<List<OwnerVerificationAdminResponse>> getVerifications(
            @RequestParam(defaultValue = "PENDING") String status) {
        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header(HttpHeaders.PRAGMA, "no-cache")
                .header("X-Content-Type-Options", "nosniff")
                .body(adminService.getOwnerVerifications(status));
    }

    @GetMapping("/{ownerId}/document")
    public ResponseEntity<ByteArrayResource> getDocument(
            @PathVariable String ownerId,
            @RequestParam(required = false) String documentRef) {
        AdminService.VerificationDocument document = adminService.getVerificationDocument(ownerId, documentRef);
        String safeFilename = (document.filename() == null || document.filename().isBlank())
                ? "verification-document"
                : document.filename().replaceAll("[^A-Za-z0-9._-]", "_");
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(document.contentType()))
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        "inline; filename=\"" + safeFilename + "\"")
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header(HttpHeaders.PRAGMA, "no-cache")
                .header("X-Content-Type-Options", "nosniff")
                .header("X-Document-Ref", document.documentRef())
                .body(new ByteArrayResource(document.data()));
    }

    @PatchMapping("/{ownerId}/approve")
    public ResponseEntity<String> approve(
            @PathVariable String ownerId,
            @Valid @RequestBody ApproveOwnerVerificationRequest request) {
        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header(HttpHeaders.PRAGMA, "no-cache")
                .body(adminService.approveOwnerVerification(ownerId, request.expectedDocumentRef()));
    }

    @PatchMapping("/{ownerId}/reject")
    public ResponseEntity<String> reject(
            @PathVariable String ownerId,
            @Valid @RequestBody RejectOwnerVerificationRequest request) {
        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header(HttpHeaders.PRAGMA, "no-cache")
                .body(adminService.rejectOwnerVerification(
                        ownerId, request.reason(), request.expectedDocumentRef()));
    }
}
