package com.studentpg.security;

import com.studentpg.common.exception.ConflictException;
import com.studentpg.infrastructure.cloudinary.CloudinaryService;
import com.studentpg.infrastructure.email.EmailService;
import com.studentpg.modules.admin.repository.AdminRepository;
import com.studentpg.modules.admin.service.AdminService;
import com.studentpg.modules.owner.dto.request.OwnerVerificationRequest;
import com.studentpg.modules.owner.entity.Owner;
import com.studentpg.modules.owner.entity.VerificationStatus;
import com.studentpg.modules.owner.repository.OwnerRepository;
import com.studentpg.modules.owner.service.OwnerService;
import com.studentpg.modules.pg.entity.PG;
import com.studentpg.modules.pg.entity.PGImage;
import com.studentpg.modules.pg.entity.UnassignedImageUpload;
import com.studentpg.modules.pg.repository.PGRepository;
import com.studentpg.modules.pg.repository.UnassignedImageUploadRepository;
import com.studentpg.modules.pg.service.PGService;
import com.studentpg.security.jwt.JwtService;
import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.data.mongo.DataMongoTest;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Real local MongoDB integration tests for Batch 1 atomicity, conditional KYC updates,
 * legacy null/missing/empty identifiers, and unique publicId index behavior.
 */
@DataMongoTest
@ActiveProfiles("test")
class Batch1MongoAtomicityIntegrationTest {

    private static final String CLOUD_NAME = "demo";
    private static final byte[] VALID_PDF = new byte[]{'%', 'P', 'D', 'F', '-', '1', '.', '4', 0x0A};

    @Autowired private MongoTemplate mongoTemplate;
    @Autowired private PGRepository pgRepository;
    @Autowired private OwnerRepository ownerRepository;
    @Autowired private AdminRepository adminRepository;
    @Autowired private UnassignedImageUploadRepository unassignedRepo;

    private CloudinaryService cloudinaryService;
    private PGService pgService;
    private OwnerService ownerService;
    private AdminService adminService;

    @BeforeEach
    void setUp() {
        mongoTemplate.dropCollection("pgs");
        mongoTemplate.dropCollection("owners");
        mongoTemplate.dropCollection("unassigned_image_uploads");
        mongoTemplate.indexOps(UnassignedImageUpload.class)
                .ensureIndex(new Index().on("publicId", Sort.Direction.ASC).unique());

        cloudinaryService = mock(CloudinaryService.class);
        when(cloudinaryService.getCloudName()).thenReturn(CLOUD_NAME);

        pgService = new PGService(pgRepository, ownerRepository, cloudinaryService, unassignedRepo);
        ownerService = new OwnerService(
                ownerRepository, adminRepository, mock(JwtService.class), cloudinaryService,
                mock(EmailService.class), mock(PasswordEncoder.class), mongoTemplate);
        adminService = new AdminService(pgRepository, ownerRepository, cloudinaryService, mongoTemplate);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private PGImage img(String suffix) {
        String pid = "studentpg/" + suffix;
        return new PGImage(pid, "https://res.cloudinary.com/" + CLOUD_NAME + "/image/upload/v1/" + pid + ".jpg");
    }

    private PG pg(List<PGImage> images) {
        PG pg = new PG();
        pg.setPgName("Atomic Test Residency");
        pg.setCity("Bhopal");
        pg.setState("MP");
        pg.setAddress("MP Nagar Zone 1");
        pg.setLandmark("MP Nagar");
        pg.setPincode("462011");
        pg.setRent(new BigDecimal("7500"));
        pg.setImages(images);
        return pg;
    }

    private OwnerVerificationRequest aadhaarReq() {
        OwnerVerificationRequest req = new OwnerVerificationRequest();
        req.setLegalName("Ravi Verma");
        req.setDocumentType("AADHAAR");
        req.setDocumentNumber("123456789012");
        return req;
    }

    private Owner saveOwner(String email, VerificationStatus status) {
        Owner owner = new Owner();
        owner.setName("Ravi Verma");
        owner.setEmail(email);
        owner.setPhone("9876543210");
        owner.setRole("OWNER");
        owner.setActive(true);
        owner.setEmailVerified(true);
        owner.setTokenVersion(3L);
        owner.setVerificationStatus(status);
        return ownerRepository.save(owner);
    }

    private void authAs(String email, String role) {
        TestingAuthenticationToken auth = new TestingAuthenticationToken(email, "pw", "ROLE_" + role);
        auth.setAuthenticated(true);
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    @Test
    void uniquePublicIdIndexRejectsDuplicateUploadRecords() {
        unassignedRepo.save(new UnassignedImageUpload("studentpg/dup-1", "owner-a", Instant.now()));
        assertThatThrownBy(() -> unassignedRepo.save(
                new UnassignedImageUpload("studentpg/dup-1", "owner-b", Instant.now())))
                .isInstanceOf(DuplicateKeyException.class);
        assertThat(unassignedRepo.count()).isEqualTo(1L);
    }

    @Test
    void deleteByPublicIdAndOwnerIdIsAtomicAcrossConcurrentThreadsAndCrossOwnerBlocked() throws Exception {
        unassignedRepo.save(new UnassignedImageUpload("studentpg/race-1", "owner-a", Instant.now()));

        assertThat(unassignedRepo.deleteByPublicIdAndOwnerId("studentpg/race-1", "owner-b")).isZero();
        assertThat(unassignedRepo.findByPublicId("studentpg/race-1")).isPresent();

        int threads = 8;
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        AtomicInteger claimedCount = new AtomicInteger();
        List<Future<?>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    try {
                        start.await();
                        if (unassignedRepo.deleteByPublicIdAndOwnerId("studentpg/race-1", "owner-a") == 1L) {
                            claimedCount.incrementAndGet();
                        }
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }));
            }
            start.countDown();
            for (Future<?> f : futures) {
                f.get();
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(claimedCount.get()).isEqualTo(1);
        assertThat(unassignedRepo.findByPublicId("studentpg/race-1")).isEmpty();
    }

    @Test
    void concurrentOwnerAddPGAllowsOnlyOneListingToAttachSharedUpload() throws Exception {
        Owner owner = saveOwner("owner.real@example.com", VerificationStatus.NOT_VERIFIED);
        unassignedRepo.saveAll(List.of(
                new UnassignedImageUpload("studentpg/shared-real", owner.getId(), Instant.now()),
                new UnassignedImageUpload("studentpg/a2", owner.getId(), Instant.now()),
                new UnassignedImageUpload("studentpg/a3", owner.getId(), Instant.now()),
                new UnassignedImageUpload("studentpg/b2", owner.getId(), Instant.now()),
                new UnassignedImageUpload("studentpg/b3", owner.getId(), Instant.now())
        ));

        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger successes = new AtomicInteger();
        AtomicInteger denied = new AtomicInteger();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> f1 = pool.submit(() -> {
                authAs(owner.getEmail(), "OWNER");
                try {
                    start.await();
                    pgService.addPG(pg(List.of(img("shared-real"), img("a2"), img("a3"))));
                    successes.incrementAndGet();
                } catch (AccessDeniedException ex) {
                    denied.incrementAndGet();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    SecurityContextHolder.clearContext();
                }
            });
            Future<?> f2 = pool.submit(() -> {
                authAs(owner.getEmail(), "OWNER");
                try {
                    start.await();
                    pgService.addPG(pg(List.of(img("shared-real"), img("b2"), img("b3"))));
                    successes.incrementAndGet();
                } catch (AccessDeniedException ex) {
                    denied.incrementAndGet();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    SecurityContextHolder.clearContext();
                }
            });
            start.countDown();
            f1.get();
            f2.get();
        } finally {
            pool.shutdownNow();
        }

        assertThat(successes.get()).isEqualTo(1);
        assertThat(denied.get()).isEqualTo(1);
        assertThat(pgRepository.count()).isEqualTo(1L);
    }

    @Test
    void conditionalKycUpdateHandlesMissingNullAndEmptyLegacyIdentifiers() throws Exception {
        MockMultipartFile pdf = new MockMultipartFile("document", "aadhaar.pdf", "application/pdf", VALID_PDF);

        // 1. Missing field (raw BSON doc without verificationDocumentPublicId)
        String missingId = "legacy-missing";
        mongoTemplate.insert(new Document("_id", missingId)
                .append("name", "Legacy Missing")
                .append("email", "missing@example.com")
                .append("active", true)
                .append("verificationStatus", "NOT_VERIFIED"), "owners");
        when(cloudinaryService.uploadVerificationDocument(any())).thenReturn(Map.of(
                "publicId", "studentpg/owner-verifications/doc-missing-new",
                "format", "pdf",
                "resourceType", "raw"
        ));
        authAs("missing@example.com", "OWNER");
        assertThat(ownerService.submitVerification(aadhaarReq(), pdf)).contains("successfully");
        assertThat(ownerRepository.findById(missingId).orElseThrow().getVerificationDocumentPublicId())
                .isEqualTo("studentpg/owner-verifications/doc-missing-new");

        // 2. Explicit null field
        String nullId = "legacy-null";
        mongoTemplate.insert(new Document("_id", nullId)
                .append("name", "Legacy Null")
                .append("email", "null@example.com")
                .append("active", true)
                .append("verificationStatus", "REJECTED")
                .append("verificationDocumentPublicId", null), "owners");
        when(cloudinaryService.uploadVerificationDocument(any())).thenReturn(Map.of(
                "publicId", "studentpg/owner-verifications/doc-null-new",
                "format", "pdf",
                "resourceType", "raw"
        ));
        authAs("null@example.com", "OWNER");
        assertThat(ownerService.submitVerification(aadhaarReq(), pdf)).contains("successfully");
        assertThat(ownerRepository.findById(nullId).orElseThrow().getVerificationDocumentPublicId())
                .isEqualTo("studentpg/owner-verifications/doc-null-new");

        // 3. Explicit empty string field
        String emptyId = "legacy-empty";
        mongoTemplate.insert(new Document("_id", emptyId)
                .append("name", "Legacy Empty")
                .append("email", "empty@example.com")
                .append("active", true)
                .append("verificationStatus", "REJECTED")
                .append("verificationDocumentPublicId", ""), "owners");
        when(cloudinaryService.uploadVerificationDocument(any())).thenReturn(Map.of(
                "publicId", "studentpg/owner-verifications/doc-empty-new",
                "format", "pdf",
                "resourceType", "raw"
        ));
        authAs("empty@example.com", "OWNER");
        assertThat(ownerService.submitVerification(aadhaarReq(), pdf)).contains("successfully");
        assertThat(ownerRepository.findById(emptyId).orElseThrow().getVerificationDocumentPublicId())
                .isEqualTo("studentpg/owner-verifications/doc-empty-new");
    }

    @Test
    void concurrentKycReplacementsAndAdminReviewsAreAtomicAndPreserveUnrelatedFields() throws Exception {
        Owner owner = saveOwner("kyc.race@example.com", VerificationStatus.REJECTED);
        owner.setVerificationDocumentPublicId("studentpg/owner-verifications/orig");
        owner.setVerificationDocumentResourceType("raw");
        ownerRepository.save(owner);

        AtomicInteger uploadSeq = new AtomicInteger();
        when(cloudinaryService.uploadVerificationDocument(any())).thenAnswer(inv -> Map.of(
                "publicId", "studentpg/owner-verifications/sub-" + uploadSeq.incrementAndGet(),
                "format", "pdf",
                "resourceType", "raw"
        ));

        MockMultipartFile pdf = new MockMultipartFile("document", "aadhaar.pdf", "application/pdf", VALID_PDF);
        CountDownLatch submitLatch = new CountDownLatch(1);
        AtomicInteger submitWins = new AtomicInteger();
        AtomicInteger submitLosses = new AtomicInteger();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> s1 = pool.submit(() -> {
                authAs(owner.getEmail(), "OWNER");
                try {
                    submitLatch.await();
                    ownerService.submitVerification(aadhaarReq(), pdf);
                    submitWins.incrementAndGet();
                } catch (IllegalStateException ex) {
                    submitLosses.incrementAndGet();
                } catch (Exception e) {
                    throw new RuntimeException(e);
                } finally {
                    SecurityContextHolder.clearContext();
                }
            });
            Future<?> s2 = pool.submit(() -> {
                authAs(owner.getEmail(), "OWNER");
                try {
                    submitLatch.await();
                    ownerService.submitVerification(aadhaarReq(), pdf);
                    submitWins.incrementAndGet();
                } catch (IllegalStateException ex) {
                    submitLosses.incrementAndGet();
                } catch (Exception e) {
                    throw new RuntimeException(e);
                } finally {
                    SecurityContextHolder.clearContext();
                }
            });
            submitLatch.countDown();
            s1.get();
            s2.get();

            assertThat(submitWins.get()).isEqualTo(1);
            assertThat(submitLosses.get()).isEqualTo(1);

            Owner afterSubmit = ownerRepository.findById(owner.getId()).orElseThrow();
            assertThat(afterSubmit.getVerificationStatus()).isEqualTo(VerificationStatus.PENDING);
            assertThat(afterSubmit.getVerificationDocumentPublicId()).startsWith("studentpg/owner-verifications/sub-");

            // Concurrent Admin Approve vs Reject on the same PENDING document
            CountDownLatch reviewLatch = new CountDownLatch(1);
            AtomicInteger reviewWins = new AtomicInteger();
            AtomicInteger reviewConflicts = new AtomicInteger();
            Future<?> r1 = pool.submit(() -> {
                authAs("admin1@studentpg.in", "ADMIN");
                try {
                    reviewLatch.await();
                    adminService.approveOwnerVerification(owner.getId());
                    reviewWins.incrementAndGet();
                } catch (ConflictException ex) {
                    reviewConflicts.incrementAndGet();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    SecurityContextHolder.clearContext();
                }
            });
            Future<?> r2 = pool.submit(() -> {
                authAs("admin2@studentpg.in", "ADMIN");
                try {
                    reviewLatch.await();
                    adminService.rejectOwnerVerification(owner.getId(), "Blurry Aadhaar copy");
                    reviewWins.incrementAndGet();
                } catch (ConflictException ex) {
                    reviewConflicts.incrementAndGet();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    SecurityContextHolder.clearContext();
                }
            });
            reviewLatch.countDown();
            r1.get();
            r2.get();

            assertThat(reviewWins.get()).isEqualTo(1);
            assertThat(reviewConflicts.get()).isEqualTo(1);

            Owner afterReview = ownerRepository.findById(owner.getId()).orElseThrow();
            assertThat(afterReview.getVerificationStatus()).isIn(VerificationStatus.VERIFIED, VerificationStatus.REJECTED);
            assertThat(afterReview.getName()).isEqualTo("Ravi Verma");
            assertThat(afterReview.getPhone()).isEqualTo("9876543210");
            assertThat(afterReview.getTokenVersion()).isEqualTo(3L);
        } finally {
            pool.shutdownNow();
        }
    }
}
