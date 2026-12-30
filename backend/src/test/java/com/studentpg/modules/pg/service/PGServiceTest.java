package com.studentpg.modules.pg.service;

import com.studentpg.common.exception.ResourceNotFoundException;
import com.studentpg.infrastructure.cloudinary.CloudinaryService;
import com.studentpg.modules.owner.entity.Owner;
import com.studentpg.modules.owner.entity.VerificationStatus;
import com.studentpg.modules.owner.repository.OwnerRepository;
import com.studentpg.modules.pg.entity.ApprovalStatus;
import com.studentpg.modules.pg.entity.PG;
import com.studentpg.modules.pg.entity.PGImage;
import com.studentpg.modules.pg.entity.PropertyType;
import com.studentpg.modules.pg.entity.RoomPriceEntry;
import com.studentpg.modules.pg.entity.RoomType;
import com.studentpg.modules.pg.repository.PGRepository;
import com.studentpg.modules.pg.repository.UnassignedImageUploadRepository;
import com.studentpg.modules.pg.entity.UnassignedImageUpload;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PGServiceTest {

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

    @InjectMocks
    private PGService pgService;

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private Owner mockAuthenticatedOwner(String id, String email, VerificationStatus status) {
        Owner owner = new Owner();
        owner.setId(id);
        owner.setEmail(email);
        owner.setActive(true);
        owner.setVerificationStatus(status);
        TestingAuthenticationToken auth = new TestingAuthenticationToken(email, "pw", "ROLE_OWNER");
        auth.setAuthenticated(true);
        SecurityContextHolder.getContext().setAuthentication(auth);
        when(ownerRepository.findByEmailIgnoreCase(email)).thenReturn(Optional.of(owner));
        return owner;
    }

    private PGImage image(String id) {
        return new PGImage(id, "https://res.cloudinary.com/demo/image/upload/v1/" + id + ".jpg");
    }

    private void stubOwnedUploads(String ownerId, String... publicIds) {
        when(cloudinaryService.getCloudName()).thenReturn("demo");
        for (String publicId : publicIds) {
            String url = "https://res.cloudinary.com/demo/image/upload/v1/" + publicId + ".jpg";
            when(unassignedImageUploadRepository.findByPublicId(publicId))
                    .thenReturn(Optional.of(new UnassignedImageUpload(publicId, ownerId, java.time.Instant.now(), url, "jpg", "image")));
            when(unassignedImageUploadRepository.deleteByPublicIdAndOwnerId(publicId, ownerId)).thenReturn(1L);
        }
    }

    @Test
    void getOwnerPGsThrowsWhenNoAuthenticatedOwnerExists() {
        Pageable pageable = PageRequest.of(0, 10);

        assertThatThrownBy(() -> pgService.getOwnerPGs(pageable))
                .isInstanceOf(SecurityException.class)
                .hasMessage("Authentication required.");
        verifyNoInteractions(pgRepository);
    }

    @Test
    void addPGAllowsUnverifiedActiveOwnerToSubmitPendingPGWithThreeImages() {
        mockAuthenticatedOwner("owner-1", "owner1@example.com", VerificationStatus.NOT_VERIFIED);

        PG pg = new PG();
        pg.setId("client-spoofed-id");
        pg.setOwnerId("client-spoofed-owner");
        pg.setPgName("MP Nagar Stay");
        pg.setCity("Bhopal");
        pg.setState("MP");
        pg.setAddress("Zone 1");
        pg.setPincode("462011");
        pg.setRent(new java.math.BigDecimal("6500"));
        pg.setImages(List.of(image("studentpg/1"), image("studentpg/2"), image("studentpg/3")));
        stubOwnedUploads("owner-1", "studentpg/1", "studentpg/2", "studentpg/3");

        when(pgRepository.save(any(PG.class))).thenAnswer(inv -> inv.getArgument(0));

        String result = pgService.addPG(pg);

        assertThat(result).isEqualTo("PG added successfully. Waiting for admin approval.");
        assertThat(pg.getId()).isNull();
        assertThat(pg.getOwnerId()).isEqualTo("owner-1");
        assertThat(pg.getApprovalStatus()).isEqualTo(ApprovalStatus.PENDING);
        assertThat(pg.getPropertyType()).isEqualTo(PropertyType.PG);
        assertThat(pg.isFeatured()).isFalse();
        verify(pgRepository).save(pg);
    }

    @Test
    void addPGNormalizesRoomPricingMasksAadhaarAndBlocksSelfFeaturing() {
        Owner owner = mockAuthenticatedOwner("owner-1", "owner1@example.com", VerificationStatus.NOT_VERIFIED);

        PG pg = new PG();
        pg.setPgName("Arera Heights");
        pg.setCity("Bhopal");
        pg.setState("MP");
        pg.setAddress("Arera Colony");
        pg.setPincode("462016");
        pg.setPropertyType(PropertyType.ROOM);
        pg.setFeatured(true);
        pg.setFeaturedUntil(java.time.Instant.now().plusSeconds(86400));
        pg.setContactPhone("9876543210");
        pg.setConfirmContactPhone("9876543210");
        pg.setAadhaarNumber("1234 5678 9012");
        pg.setRoomPricing(List.of(
                new RoomPriceEntry(RoomType.SINGLE, new java.math.BigDecimal("9000")),
                new RoomPriceEntry(RoomType.DOUBLE, new java.math.BigDecimal("6000"))
        ));
        pg.setImages(List.of(image("studentpg/1"), image("studentpg/2"), image("studentpg/3")));
        stubOwnedUploads("owner-1", "studentpg/1", "studentpg/2", "studentpg/3");

        when(pgRepository.save(any(PG.class))).thenAnswer(inv -> inv.getArgument(0));

        pgService.addPG(pg);

        assertThat(pg.getRent()).isEqualByComparingTo("6000");
        assertThat(pg.getPropertyType()).isEqualTo(PropertyType.ROOM);
        assertThat(pg.isFeatured()).isFalse();
        assertThat(pg.getFeaturedUntil()).isNull();
        assertThat(pg.getAadhaarNumber()).isNull();
        assertThat(owner.getPhone()).isEqualTo("9876543210");
        assertThat(owner.getVerificationDocumentType()).isEqualTo("AADHAAR");
        assertThat(owner.getVerificationDocumentNumber()).isEqualTo("XXXX-XXXX-9012");
        verify(ownerRepository, org.mockito.Mockito.never()).save(any(Owner.class));
        org.mockito.ArgumentCaptor<Update> updateCaptor = org.mockito.ArgumentCaptor.forClass(Update.class);
        org.mockito.ArgumentCaptor<Query> queryCaptor = org.mockito.ArgumentCaptor.forClass(Query.class);
        verify(mongoTemplate, org.mockito.Mockito.times(3)).updateFirst(
                queryCaptor.capture(), updateCaptor.capture(), org.mockito.ArgumentMatchers.eq(Owner.class));
        String allQueries = queryCaptor.getAllValues().stream()
                .map(q -> q.getQueryObject().toString()).reduce("", String::concat);
        String allUpdates = updateCaptor.getAllValues().stream()
                .map(u -> u.getUpdateObject().toString()).reduce("", String::concat);
        assertThat(allQueries).contains("verificationStatus").contains("VERIFIED");
        assertThat(allUpdates).contains("9876543210").contains("XXXX-XXXX-9012");
    }

    @Test
    void addPGRejectsMismatchedContactPhone() {
        mockAuthenticatedOwner("owner-1", "owner1@example.com", VerificationStatus.NOT_VERIFIED);

        PG pg = new PG();
        pg.setPgName("MP Nagar Stay");
        pg.setCity("Bhopal");
        pg.setState("MP");
        pg.setAddress("Zone 1");
        pg.setPincode("462011");
        pg.setRent(new java.math.BigDecimal("7000"));
        pg.setContactPhone("9876543210");
        pg.setConfirmContactPhone("9876543211");
        pg.setImages(List.of(image("studentpg/1"), image("studentpg/2"), image("studentpg/3")));
        stubOwnedUploads("owner-1", "studentpg/1", "studentpg/2", "studentpg/3");

        assertThatThrownBy(() -> pgService.addPG(pg))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Contact number and confirm mobile number must match.");
    }

    @Test
    void addPGRejectsInvalidAadhaarNumber() {
        mockAuthenticatedOwner("owner-1", "owner1@example.com", VerificationStatus.NOT_VERIFIED);

        PG pg = new PG();
        pg.setPgName("MP Nagar Stay");
        pg.setCity("Bhopal");
        pg.setState("MP");
        pg.setAddress("Zone 1");
        pg.setPincode("462011");
        pg.setRent(new java.math.BigDecimal("7000"));
        pg.setAadhaarNumber("12345");
        pg.setImages(List.of(image("studentpg/1"), image("studentpg/2"), image("studentpg/3")));
        stubOwnedUploads("owner-1", "studentpg/1", "studentpg/2", "studentpg/3");

        assertThatThrownBy(() -> pgService.addPG(pg))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Aadhaar number must contain exactly 12 digits.");
    }

    @Test
    void addPGThrowsIllegalArgumentWhenFewerThanThreeImages() {
        mockAuthenticatedOwner("owner-1", "owner1@example.com", VerificationStatus.VERIFIED);

        PG pg = new PG();
        pg.setPgName("MP Nagar Stay");
        pg.setCity("Bhopal");
        pg.setState("MP");
        pg.setAddress("Zone 1");
        pg.setPincode("462011");
        pg.setRent(new java.math.BigDecimal("6500"));
        pg.setImages(List.of(image("studentpg/1"), image("studentpg/2")));

        assertThatThrownBy(() -> pgService.addPG(pg))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("At least 3 images are required.");
        verifyNoInteractions(pgRepository);
    }

    @Test
    void deletePGThrowsNotFoundWhenMissing() {
        mockAuthenticatedOwner("owner-1", "owner1@example.com", VerificationStatus.VERIFIED);
        when(pgRepository.findById("missing-id")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> pgService.deletePG("missing-id"))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("PG not found.");
    }

    @Test
    void deletePGThrowsSecurityExceptionWhenOwnedByAnotherOwner() {
        mockAuthenticatedOwner("owner-1", "owner1@example.com", VerificationStatus.VERIFIED);
        PG otherPg = new PG();
        otherPg.setId("pg-2");
        otherPg.setOwnerId("owner-2");
        when(pgRepository.findById("pg-2")).thenReturn(Optional.of(otherPg));

        assertThatThrownBy(() -> pgService.deletePG("pg-2"))
                .isInstanceOf(SecurityException.class)
                .hasMessage("Access denied.");
    }

    @Test
    void uploadImagesThrowsIllegalArgumentWhenEmpty() {
        mockAuthenticatedOwner("owner-1", "owner1@example.com", VerificationStatus.VERIFIED);

        assertThatThrownBy(() -> pgService.uploadImages("pg-1", new org.springframework.web.multipart.MultipartFile[0]))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("At least one image is required.");
    }

    @Test
    void deleteImageThrowsNotFoundWhenImageMissing() {
        mockAuthenticatedOwner("owner-1", "owner1@example.com", VerificationStatus.VERIFIED);
        PG pg = new PG();
        pg.setId("pg-1");
        pg.setOwnerId("owner-1");
        pg.setImages(List.of(image("studentpg/1")));
        when(pgRepository.findById("pg-1")).thenReturn(Optional.of(pg));

        assertThatThrownBy(() -> pgService.deleteImage("pg-1", "studentpg/nonexistent", "legacy"))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Image not found.");
    }
}
