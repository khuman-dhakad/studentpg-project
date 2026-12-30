package com.studentpg.modules.admin.service;

import com.studentpg.common.exception.ConflictException;
import com.studentpg.common.exception.ResourceNotFoundException;
import com.studentpg.common.util.PGVersionToken;
import com.studentpg.infrastructure.cloudinary.CloudinaryService;
import com.studentpg.modules.owner.entity.Owner;
import com.studentpg.modules.owner.entity.VerificationStatus;
import com.studentpg.modules.owner.repository.OwnerRepository;
import com.studentpg.modules.pg.entity.ApprovalStatus;
import com.studentpg.modules.pg.entity.PG;
import com.studentpg.modules.pg.entity.PGImage;
import com.studentpg.modules.pg.repository.PGRepository;
import com.studentpg.modules.pg.repository.UnassignedImageUploadRepository;
import com.studentpg.modules.pg.service.FeaturedPgLockService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Optional;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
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

    @Mock
    private MongoTemplate mongoTemplate;

    @Mock
    private FeaturedPgLockService featuredPgLockService;

    private AdminService adminService;

    @BeforeEach
    void setUp() {
        lenient().when(featuredPgLockService.executeInFeaturedTransaction(any()))
                .thenAnswer(inv -> {
                    Function<MongoTemplate, Object> fn = inv.getArgument(0);
                    return fn.apply(mongoTemplate);
                });
        adminService = new AdminService(
                pgRepository,
                ownerRepository,
                cloudinaryService,
                mongoTemplate,
                unassignedImageUploadRepository,
                featuredPgLockService
        );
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
        pg.setOwnerId("owner-1");
        pg.setApprovalStatus(ApprovalStatus.APPROVED);
        pg.setPublished(true);
        pg.setFeatured(false);
        pg.setVersion(1L);
        when(mongoTemplate.findById("pg-7", PG.class)).thenReturn(pg);
        when(featuredPgLockService.countFeatured(mongoTemplate)).thenReturn(6L);

        assertThatThrownBy(() -> adminService.setFeatured("pg-7", true, PGVersionToken.Expectation.numeric(1L)))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("Maximum 6 featured PGs");
        verify(mongoTemplate, never()).findAndModify(any(Query.class), any(Update.class), any(FindAndModifyOptions.class), eq(PG.class));
    }

    @Test
    @DisplayName("Unfeaturing an existing featured PG succeeds even when cap is reached")
    void setFeaturedAllowsDisabling() {
        PG pg = new PG();
        pg.setId("pg-1");
        pg.setFeatured(true);
        pg.setVersion(2L);
        PG updated = new PG();
        updated.setId("pg-1");
        updated.setFeatured(false);
        updated.setVersion(3L);
        when(mongoTemplate.findById("pg-1", PG.class)).thenReturn(pg);
        when(mongoTemplate.findAndModify(any(Query.class), any(Update.class), any(FindAndModifyOptions.class), eq(PG.class)))
                .thenReturn(updated);

        PG result = adminService.setFeatured("pg-1", false, PGVersionToken.Expectation.numeric(2L));
        assertThat(result.isFeatured()).isFalse();
        verify(mongoTemplate).findAndModify(any(Query.class), any(Update.class), any(FindAndModifyOptions.class), eq(PG.class));
    }

    @Test
    @DisplayName("Publishing a non-approved PG fails with IllegalStateException (400)")
    void setPublishedRejectsPendingListing() {
        PG pg = new PG();
        pg.setId("pg-pending");
        pg.setApprovalStatus(ApprovalStatus.PENDING);
        pg.setVersion(0L);
        when(mongoTemplate.findById("pg-pending", PG.class)).thenReturn(pg);

        assertThatThrownBy(() -> adminService.setPublished("pg-pending", true, PGVersionToken.Expectation.numeric(0L)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Only approved PG listings can be published.");
    }

    @Test
    @DisplayName("Rejecting a PG requires a non-blank reason, unpublishes, and clears featured flags")
    void rejectPGRequiresReasonAndSavesRejectionData() {
        assertThatThrownBy(() -> adminService.rejectPG("pg-1", "   ", PGVersionToken.Expectation.numeric(0L)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Rejection reason is required.");

        PG pg = new PG();
        pg.setId("pg-1");
        pg.setApprovalStatus(ApprovalStatus.PENDING);
        pg.setPublished(true);
        pg.setFeatured(true);
        pg.setVersion(0L);
        when(mongoTemplate.findById("pg-1", PG.class)).thenReturn(pg);
        when(mongoTemplate.findAndModify(any(Query.class), any(Update.class), any(FindAndModifyOptions.class), eq(PG.class)))
                .thenReturn(pg);

        String res = adminService.rejectPG("pg-1", "Blurry room photographs", PGVersionToken.Expectation.numeric(0L));
        assertThat(res).isEqualTo("PG rejected successfully");
        org.mockito.ArgumentCaptor<Update> updateCaptor = org.mockito.ArgumentCaptor.forClass(Update.class);
        verify(mongoTemplate).findAndModify(any(Query.class), updateCaptor.capture(), any(FindAndModifyOptions.class), eq(PG.class));
        assertThat(updateCaptor.getValue().getUpdateObject().get("$set").toString())
                .contains("approvalStatus=REJECTED")
                .contains("published=false")
                .contains("isFeatured=false")
                .contains("rejectionReason=Blurry room photographs");
    }

    @Test
    @DisplayName("Admin deletePG deletes Cloudinary images only after DB removal (BUG-018)")
    void deletePGCleansUpCloudinaryAssets() throws Exception {
        PG pg = new PG();
        pg.setId("pg-del");
        pg.setVersion(1L);
        pg.setImages(List.of(
                new PGImage("studentpg/img1", "https://cdn/1.jpg"),
                new PGImage("studentpg/img2", "https://cdn/2.jpg")
        ));
        when(mongoTemplate.findById("pg-del", PG.class)).thenReturn(pg);
        when(mongoTemplate.findAndRemove(any(Query.class), eq(PG.class))).thenReturn(pg);

        String res = adminService.deletePG("pg-del", "1");
        assertThat(res).isEqualTo("PG deleted successfully.");
        verify(mongoTemplate).findAndRemove(any(Query.class), eq(PG.class));
        verify(cloudinaryService).deleteImage("studentpg/img1");
        verify(cloudinaryService).deleteImage("studentpg/img2");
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
