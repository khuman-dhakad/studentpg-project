package com.studentpg.modules.admin.service;

import com.studentpg.common.exception.ConflictException;
import com.studentpg.common.exception.ResourceNotFoundException;
import com.studentpg.infrastructure.cloudinary.CloudinaryService;
import com.studentpg.modules.owner.entity.Owner;
import com.studentpg.modules.owner.entity.VerificationStatus;
import com.studentpg.modules.owner.repository.OwnerRepository;
import com.studentpg.modules.pg.entity.ApprovalStatus;
import com.studentpg.modules.pg.entity.PG;
import com.studentpg.modules.pg.entity.PGImage;
import com.studentpg.modules.pg.repository.PGRepository;
import com.studentpg.modules.pg.repository.UnassignedImageUploadRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AdminModerationAndCrudTest {

    @Mock
    private PGRepository pgRepository;

    @Mock
    private OwnerRepository ownerRepository;

    @Mock
    private CloudinaryService cloudinaryService;

    @Mock
    private UnassignedImageUploadRepository unassignedImageUploadRepository;

    private AdminService adminService;

    @BeforeEach
    void setUp() {
        adminService = new AdminService(pgRepository, ownerRepository, cloudinaryService, null, unassignedImageUploadRepository);
        TestingAuthenticationToken auth = new TestingAuthenticationToken("admin@studentpg.in", "pw", "ROLE_ADMIN");
        auth.setAuthenticated(true);
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("Enabling featured throws ConflictException (409) when 6 PGs are already featured")
    void setFeaturedEnforcesMaxSixCap() {
        PG pg = new PG();
        pg.setId("pg-7");
        pg.setFeatured(false);
        when(pgRepository.findById("pg-7")).thenReturn(Optional.of(pg));
        when(pgRepository.countByIsFeaturedTrue()).thenReturn(6L);

        assertThatThrownBy(() -> adminService.setFeatured("pg-7", true))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("Maximum 6 featured PGs");
        verify(pgRepository, never()).save(any());
    }

    @Test
    @DisplayName("Unfeaturing an existing featured PG succeeds even when cap is reached")
    void setFeaturedAllowsDisabling() {
        PG pg = new PG();
        pg.setId("pg-1");
        pg.setFeatured(true);
        when(pgRepository.findById("pg-1")).thenReturn(Optional.of(pg));
        when(pgRepository.save(pg)).thenReturn(pg);

        PG result = adminService.setFeatured("pg-1", false);
        assertThat(result.isFeatured()).isFalse();
        verify(pgRepository).save(pg);
    }

    @Test
    @DisplayName("Publishing a non-approved PG fails with IllegalStateException (400)")
    void setPublishedRejectsPendingListing() {
        PG pg = new PG();
        pg.setId("pg-pending");
        pg.setApprovalStatus(ApprovalStatus.PENDING);
        when(pgRepository.findById("pg-pending")).thenReturn(Optional.of(pg));

        assertThatThrownBy(() -> adminService.setPublished("pg-pending", true))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Only approved PG listings can be published.");
    }

    @Test
    @DisplayName("Rejecting a PG requires a non-blank reason and unpublishes the listing")
    void rejectPGRequiresReasonAndSavesRejectionData() {
        assertThatThrownBy(() -> adminService.rejectPG("pg-1", "   "))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Rejection reason is required.");

        PG pg = new PG();
        pg.setId("pg-1");
        pg.setApprovalStatus(ApprovalStatus.PENDING);
        pg.setPublished(true);
        when(pgRepository.findById("pg-1")).thenReturn(Optional.of(pg));

        String res = adminService.rejectPG("pg-1", "Blurry room photographs");
        assertThat(res).isEqualTo("PG rejected successfully");
        assertThat(pg.getApprovalStatus()).isEqualTo(ApprovalStatus.REJECTED);
        assertThat(pg.isPublished()).isFalse();
        assertThat(pg.getRejectionReason()).isEqualTo("Blurry room photographs");
        verify(pgRepository).save(pg);
    }

    @Test
    @DisplayName("Admin deletePG deletes Cloudinary images before deleting document (BUG-018)")
    void deletePGCleansUpCloudinaryAssets() throws Exception {
        PG pg = new PG();
        pg.setId("pg-del");
        pg.setImages(List.of(
                new PGImage("studentpg/img1", "https://cdn/1.jpg"),
                new PGImage("studentpg/img2", "https://cdn/2.jpg")
        ));
        when(pgRepository.findById("pg-del")).thenReturn(Optional.of(pg));

        String res = adminService.deletePG("pg-del");
        assertThat(res).isEqualTo("PG deleted successfully.");
        verify(cloudinaryService).deleteImage("studentpg/img1");
        verify(cloudinaryService).deleteImage("studentpg/img2");
        verify(pgRepository).delete(pg);
    }

    @Test
    @DisplayName("Admin getPGById throws 404 when missing and masks Aadhaar when present")
    void getPGByIdEnrichesMaskedAadhaarAndThrowsNotFound() {
        when(pgRepository.findById("missing")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> adminService.getPGById("missing"))
                .isInstanceOf(ResourceNotFoundException.class);

        PG pg = new PG();
        pg.setId("pg-10");
        pg.setOwnerId("owner-10");
        Owner owner = new Owner();
        owner.setId("owner-10");
        owner.setName("Ankit Host");
        owner.setPhone("9876543210");
        owner.setVerificationStatus(VerificationStatus.PENDING);
        owner.setVerificationDocumentType("AADHAAR");
        owner.setVerificationDocumentNumber("123456789012");

        when(pgRepository.findById("pg-10")).thenReturn(Optional.of(pg));
        when(ownerRepository.findById("owner-10")).thenReturn(Optional.of(owner));

        PG result = adminService.getPGById("pg-10");
        assertThat(result.getOwnerName()).isEqualTo("Ankit Host");
        assertThat(result.getOwnerMaskedAadhaar()).isEqualTo("XXXX-XXXX-9012");
        assertThat(result.getOwnerVerificationStatus()).isEqualTo("PENDING");
    }
}
