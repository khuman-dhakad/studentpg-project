package com.studentpg.modules.student.service;

import com.studentpg.common.exception.ResourceNotFoundException;
import com.studentpg.modules.admin.service.AdminService;
import com.studentpg.modules.owner.entity.Owner;
import com.studentpg.modules.owner.entity.VerificationStatus;
import com.studentpg.modules.owner.repository.OwnerRepository;
import com.studentpg.modules.pg.entity.ApprovalStatus;
import com.studentpg.modules.pg.entity.PG;
import com.studentpg.modules.pg.repository.PGRepository;
import com.studentpg.modules.student.dto.response.PGDetailsResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.mongodb.core.MongoTemplate;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PublicVisibilityDoubleGateTest {

    @Mock
    private PGRepository pgRepository;

    @Mock
    private OwnerRepository ownerRepository;

    @Mock
    private MongoTemplate mongoTemplate;

    @Test
    void getPGDetailsThrows404WhenOwnerIsNotVerified() {
        StudentService service = new StudentService(
                pgRepository, mongoTemplate, ownerRepository, new PGPublicResponseMapper());

        PG pg = new PG();
        pg.setId("pg-unverified");
        pg.setOwnerId("owner-1");
        pg.setApprovalStatus(ApprovalStatus.APPROVED);

        Owner unverified = new Owner();
        unverified.setId("owner-1");
        unverified.setActive(true);
        unverified.setVerificationStatus(VerificationStatus.NOT_VERIFIED);

        when(pgRepository.findByIdAndApprovalStatus("pg-unverified", ApprovalStatus.APPROVED))
                .thenReturn(Optional.of(pg));
        when(ownerRepository.findById("owner-1")).thenReturn(Optional.of(unverified));

        assertThrows(ResourceNotFoundException.class, () -> service.getPGDetails("pg-unverified"));
    }

    @Test
    void getPGDetailsThrows404WhenOwnerIsInactiveOrPgMissing() {
        StudentService service = new StudentService(
                pgRepository, mongoTemplate, ownerRepository, new PGPublicResponseMapper());

        PG pg = new PG();
        pg.setId("pg-inactive");
        pg.setOwnerId("owner-2");
        pg.setApprovalStatus(ApprovalStatus.APPROVED);

        Owner inactive = new Owner();
        inactive.setId("owner-2");
        inactive.setActive(false);
        inactive.setVerificationStatus(VerificationStatus.VERIFIED);

        when(pgRepository.findByIdAndApprovalStatus("pg-inactive", ApprovalStatus.APPROVED))
                .thenReturn(Optional.of(pg));
        when(ownerRepository.findById("owner-2")).thenReturn(Optional.of(inactive));
        when(pgRepository.findByIdAndApprovalStatus("pg-pending", ApprovalStatus.APPROVED))
                .thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class, () -> service.getPGDetails("pg-inactive"));
        assertThrows(ResourceNotFoundException.class, () -> service.getPGDetails("pg-pending"));
    }

    @Test
    void getPGDetailsReturnsSanitizedListingWhenBothGatesPass() {
        StudentService service = new StudentService(
                pgRepository, mongoTemplate, ownerRepository, new PGPublicResponseMapper());

        PG pg = new PG();
        pg.setId("pg-ok");
        pg.setOwnerId("owner-ok");
        pg.setPgName("Verified Stay");
        pg.setApprovalStatus(ApprovalStatus.APPROVED);

        Owner verified = new Owner();
        verified.setId("owner-ok");
        verified.setName("Host");
        verified.setEmail("host@example.com");
        verified.setPhone("9876543210");
        verified.setWhatsappNumber("9876543210");
        verified.setActive(true);
        verified.setVerificationStatus(VerificationStatus.VERIFIED);

        when(pgRepository.findByIdAndApprovalStatus("pg-ok", ApprovalStatus.APPROVED))
                .thenReturn(Optional.of(pg));
        when(ownerRepository.findById("owner-ok")).thenReturn(Optional.of(verified));

        PGDetailsResponse res = service.getPGDetails("pg-ok");
        assertNotNull(res);
        assertEquals("pg-ok", res.getId());
        assertTrue(res.getOwner().isVerified());
    }

    @Test
    void getApprovedPGsReturnsEmptyWhenNoVerifiedActiveOwnersExist() {
        StudentService service = new StudentService(
                pgRepository, mongoTemplate, ownerRepository, new PGPublicResponseMapper());

        when(ownerRepository.findByVerificationStatusAndActiveTrue(VerificationStatus.VERIFIED))
                .thenReturn(List.of());

        Page<PG> page = service.getApprovedPGs(PageRequest.of(0, 10));
        assertTrue(page.isEmpty());
        verifyNoInteractions(pgRepository);
    }

    @Test
    void getApprovedPGsFiltersStrictlyByVerifiedActiveOwnerIds() {
        StudentService service = new StudentService(
                pgRepository, mongoTemplate, ownerRepository, new PGPublicResponseMapper());

        Owner verified = new Owner();
        verified.setId("owner-v1");
        verified.setActive(true);
        verified.setVerificationStatus(VerificationStatus.VERIFIED);

        PG pg = new PG();
        pg.setId("pg-1");
        pg.setOwnerId("owner-v1");
        pg.setApprovalStatus(ApprovalStatus.APPROVED);

        when(ownerRepository.findByVerificationStatusAndActiveTrue(VerificationStatus.VERIFIED))
                .thenReturn(List.of(verified));
        when(pgRepository.findByApprovalStatusAndOwnerIdIn(
                eq(ApprovalStatus.APPROVED), eq(List.of("owner-v1")), any()))
                .thenReturn(new PageImpl<>(List.of(pg)));

        Page<PG> result = service.getApprovedPGs(PageRequest.of(0, 10));
        assertEquals(1, result.getTotalElements());
    }

    @Test
    void adminKycApproveAndRejectEvictAllPublicCaches() throws NoSuchMethodException {
        Method approve = AdminService.class.getMethod("approveOwnerVerification", String.class, String.class);
        Method reject = AdminService.class.getMethod("rejectOwnerVerification", String.class, String.class, String.class);

        CacheEvict approveEvict = approve.getAnnotation(CacheEvict.class);
        CacheEvict rejectEvict = reject.getAnnotation(CacheEvict.class);

        assertNotNull(approveEvict, "approveOwnerVerification must evict public caches");
        assertNotNull(rejectEvict, "rejectOwnerVerification must evict public caches");
        assertTrue(approveEvict.allEntries());
        assertTrue(rejectEvict.allEntries());
        assertTrue(List.of(approveEvict.value()).containsAll(
                List.of("approvedPgs", "pgDetails", "searchSuggestions", "pgSearch")));
        assertTrue(List.of(rejectEvict.value()).containsAll(
                List.of("approvedPgs", "pgDetails", "searchSuggestions", "pgSearch")));
    }
}
