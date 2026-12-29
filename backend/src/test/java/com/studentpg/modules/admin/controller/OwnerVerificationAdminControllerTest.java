package com.studentpg.modules.admin.controller;

import com.studentpg.modules.admin.service.AdminService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

@DisplayName("OwnerVerificationAdminController Tests")
class OwnerVerificationAdminControllerTest {

    private AdminService adminService;
    private OwnerVerificationAdminController controller;

    @BeforeEach
    void setUp() {
        adminService = mock(AdminService.class);
        controller = new OwnerVerificationAdminController(adminService);

        // Authenticate as Admin
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(
                        "admin@studentpg.com",
                        "password",
                        List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))
                )
        );
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("Controller class enforces @PreAuthorize hasRole('ADMIN')")
    void controllerHasAdminRoleAnnotation() {
        PreAuthorize classPreAuth = OwnerVerificationAdminController.class.getAnnotation(PreAuthorize.class);
        assertThat(classPreAuth).isNotNull();
        assertThat(classPreAuth.value()).isEqualTo("hasRole('ADMIN')");
    }

    @Test
    @DisplayName("GET /{ownerId}/document streams bytes directly with inline Content-Disposition")
    void getDocumentStreamsDirectly() {
        byte[] docBytes = "%PDF-1.4 test".getBytes();
        String docRef = "a".repeat(64);
        when(adminService.getVerificationDocument("owner-123", null))
                .thenReturn(new AdminService.VerificationDocument(docBytes, "application/pdf", "aadhaar.pdf", docRef));

        ResponseEntity<ByteArrayResource> response = controller.getDocument("owner-123", null);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getHeaders().getContentType().toString()).isEqualTo("application/pdf");
        assertThat(response.getHeaders().getFirst("Content-Disposition")).isEqualTo("inline; filename=\"aadhaar.pdf\"");
        assertThat(response.getHeaders().getFirst("X-Document-Ref")).isEqualTo(docRef);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getByteArray()).isEqualTo(docBytes);
    }

    @Test
    @DisplayName("GET /{ownerId}/document sanitizes Content-Disposition filename against header injection")
    void getDocumentSanitizesFilename() {
        byte[] docBytes = "%PDF-1.4 test".getBytes();
        String docRef = "b".repeat(64);
        when(adminService.getVerificationDocument("owner-123", docRef))
                .thenReturn(new AdminService.VerificationDocument(
                        docBytes, "application/pdf", "../../aadhaar\"\r\nX-Injected: evil.pdf", docRef));

        ResponseEntity<ByteArrayResource> response = controller.getDocument("owner-123", docRef);

        String disposition = response.getHeaders().getFirst("Content-Disposition");
        assertThat(disposition).startsWith("inline; filename=\"");
        assertThat(disposition).doesNotContain("\r", "\n", "/", "X-Injected:");
        assertThat(disposition).isEqualTo("inline; filename=\".._.._aadhaar___X-Injected__evil.pdf\"");
        assertThat(response.getHeaders().getFirst("X-Document-Ref")).isEqualTo(docRef);
    }

    @Test
    @DisplayName("PATCH approve and reject forward expectedDocumentRef to AdminService")
    void approveAndRejectForwardExpectedDocumentRef() {
        String docRef = "c".repeat(64);
        when(adminService.approveOwnerVerification("owner-123", docRef))
                .thenReturn("Owner verification approved successfully.");
        when(adminService.rejectOwnerVerification("owner-123", "Blurred image", docRef))
                .thenReturn("Owner verification rejected.");

        assertThat(controller.approve("owner-123",
                new com.studentpg.modules.admin.dto.request.ApproveOwnerVerificationRequest(docRef)).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        assertThat(controller.reject("owner-123",
                new com.studentpg.modules.admin.dto.request.RejectOwnerVerificationRequest("Blurred image", docRef)).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        verify(adminService).approveOwnerVerification("owner-123", docRef);
        verify(adminService).rejectOwnerVerification("owner-123", "Blurred image", docRef);
    }
}
