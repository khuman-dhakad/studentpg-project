package com.studentpg.security;

import com.studentpg.common.exception.ConflictException;
import com.studentpg.common.util.VerificationDocumentRef;
import com.studentpg.infrastructure.cloudinary.CloudinaryService;
import com.studentpg.infrastructure.email.EmailService;
import com.studentpg.modules.admin.dto.response.OwnerVerificationAdminResponse;
import com.studentpg.modules.admin.repository.AdminRepository;
import com.studentpg.modules.admin.service.AdminService;
import com.studentpg.modules.owner.dto.request.OwnerVerificationRequest;
import com.studentpg.modules.owner.entity.Owner;
import com.studentpg.modules.owner.entity.VerificationStatus;
import com.studentpg.modules.owner.repository.OwnerRepository;
import com.studentpg.modules.owner.service.OwnerService;
import com.studentpg.modules.pg.entity.ApprovalStatus;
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
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.data.mongodb.core.index.PartialIndexFilter;
import org.springframework.data.mongodb.core.query.Criteria;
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
 * Real local MongoDB integration tests for Batch 1 atomicity, R-03A stale KYC documentRef,
 * R-03B unique partial multikey index on pgs.images.publicId, and R-05 PG optimistic locking.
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
        mongoTemplate.dropCollection(com.studentpg.modules.pg.service.FeaturedPgLockService.COLLECTION_NAME);
        mongoTemplate.createCollection("pgs");
        mongoTemplate.createCollection("owners");
        mongoTemplate.insert(new Document("_id", com.studentpg.modules.pg.service.FeaturedPgLockService.LOCK_ID)
                .append("rev", 0L), com.studentpg.modules.pg.service.FeaturedPgLockService.COLLECTION_NAME);
        mongoTemplate.indexOps(UnassignedImageUpload.class)
                .ensureIndex(new Index().on("publicId", Sort.Direction.ASC).unique());
        mongoTemplate.indexOps("pgs").ensureIndex(
                new Index()
                        .named("pg_images_public_id_unique_idx")
                        .on("images.publicId", Sort.Direction.ASC)
                        .unique()
                        .partial(PartialIndexFilter.of(
                                Criteria.where("images.publicId").type(2).gt("")
                        ))
        );

        cloudinaryService = mock(CloudinaryService.class);
        when(cloudinaryService.getCloudName()).thenReturn(CLOUD_NAME);

        org.springframework.data.mongodb.MongoTransactionManager txManager =
                new org.springframework.data.mongodb.MongoTransactionManager(mongoTemplate.getMongoDatabaseFactory());
        com.studentpg.modules.pg.service.FeaturedPgLockService lockService =
                new com.studentpg.modules.pg.service.FeaturedPgLockService(mongoTemplate, txManager);

        pgService = new PGService(pgRepository, ownerRepository, cloudinaryService, unassignedRepo, mongoTemplate, lockService);
        ownerService = new OwnerService(
                ownerRepository, adminRepository, mock(JwtService.class), cloudinaryService,
                mock(EmailService.class), mock(PasswordEncoder.class), mongoTemplate);
        adminService = new AdminService(pgRepository, ownerRepository, cloudinaryService, mongoTemplate, unassignedRepo, lockService);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private UnassignedImageUpload ownedUpload(String suffix, String ownerId) {
        PGImage i = img(suffix);
        return new UnassignedImageUpload(i.getPublicId(), ownerId, Instant.now(), i.getUrl(), "jpg", "image");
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
                ownedUpload("shared-real", owner.getId()),
                ownedUpload("a2", owner.getId()),
                ownedUpload("a3", owner.getId()),
                ownedUpload("b2", owner.getId()),
                ownedUpload("b3", owner.getId())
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
    void pgImagesUniquePartialIndexEnforcesUniquenessAndHandlesLegacyDocs() {
        // Legacy docs without images, empty array, null/empty publicId coexist cleanly.
        mongoTemplate.insert(new Document("_id", "leg-missing").append("pgName", "No Images"), "pgs");
        mongoTemplate.insert(new Document("_id", "leg-empty").append("pgName", "Empty").append("images", List.of()), "pgs");
        mongoTemplate.insert(new Document("_id", "leg-null-1").append("pgName", "Null1")
                .append("images", List.of(new Document("url", "/a.jpg"))), "pgs");
        mongoTemplate.insert(new Document("_id", "leg-null-2").append("pgName", "Null2")
                .append("images", List.of(new Document("publicId", "").append("url", "/b.jpg"))), "pgs");

        pgRepository.save(pg(List.of(img("unique-1"), img("unique-2"))));
        assertThatThrownBy(() -> pgRepository.save(pg(List.of(img("unique-1"), img("unique-3")))))
                .isInstanceOf(DuplicateKeyException.class);

        // Mixed array edge case: partialFilterExpression matches whole doc when ANY element has non-empty string publicId,
        // so two docs containing both null publicId and valid publicId collide on the null key.
        mongoTemplate.insert(new Document("_id", "mix-1").append("pgName", "Mix1")
                .append("images", List.of(new Document("publicId", null), new Document("publicId", "studentpg/m1"))), "pgs");
        assertThatThrownBy(() -> mongoTemplate.insert(new Document("_id", "mix-2").append("pgName", "Mix2")
                .append("images", List.of(new Document("publicId", null), new Document("publicId", "studentpg/m2"))), "pgs"))
                .isInstanceOf(DuplicateKeyException.class);

        // Admin cannot steal owner's unassigned upload
        unassignedRepo.save(new UnassignedImageUpload("studentpg/owner-only", "owner-x", Instant.now()));
        assertThatThrownBy(() -> adminService.createPG(pg(List.of(img("owner-only")))))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> adminService.createPG(pg(List.of(img("unowned-new")))))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void conditionalKycUpdateHandlesMissingNullAndEmptyLegacyIdentifiers() throws Exception {
        MockMultipartFile pdf = new MockMultipartFile("document", "aadhaar.pdf", "application/pdf", VALID_PDF);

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
    void staleAdminApprovalOfDocumentAFailsAfterRejectionAndSubmissionOfDocumentB() throws Exception {
        Owner owner = saveOwner("stale.kyc@example.com", VerificationStatus.NOT_VERIFIED);
        MockMultipartFile pdf = new MockMultipartFile("document", "aadhaar.pdf", "application/pdf", VALID_PDF);

        // 1. Owner submits Document A
        when(cloudinaryService.uploadVerificationDocument(any())).thenReturn(Map.of(
                "publicId", "studentpg/owner-verifications/doc-A",
                "format", "pdf",
                "resourceType", "raw"
        ));
        authAs(owner.getEmail(), "OWNER");
        ownerService.submitVerification(aadhaarReq(), pdf);

        // 2. Admin reads Document A and captures opaque documentRefA
        authAs("admin1@studentpg.in", "ADMIN");
        OwnerVerificationAdminResponse viewA = adminService.getOwnerVerifications("PENDING").stream()
                .filter(r -> owner.getId().equals(r.ownerId()))
                .findFirst().orElseThrow();
        String refA = viewA.documentRef();
        assertThat(VerificationDocumentRef.isValidFormat(refA)).isTrue();
        assertThat(refA).doesNotContain("doc-A").doesNotContain("123456789012");

        // 3. Document A is rejected
        adminService.rejectOwnerVerification(owner.getId(), "Blurry photo A", refA);

        // 4. Owner submits Document B (now PENDING)
        when(cloudinaryService.uploadVerificationDocument(any())).thenReturn(Map.of(
                "publicId", "studentpg/owner-verifications/doc-B",
                "format", "pdf",
                "resourceType", "raw"
        ));
        authAs(owner.getEmail(), "OWNER");
        ownerService.submitVerification(aadhaarReq(), pdf);

        // 5. Stale admin tab attempts to approve Document A using refA -> MUST fail with 409 ConflictException
        authAs("admin2@studentpg.in", "ADMIN");
        assertThatThrownBy(() -> adminService.approveOwnerVerification(owner.getId(), refA))
                .isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> adminService.getVerificationDocument(owner.getId(), refA))
                .isInstanceOf(ConflictException.class);

        // 6. Document B remains PENDING and unapproved
        Owner current = ownerRepository.findById(owner.getId()).orElseThrow();
        assertThat(current.getVerificationStatus()).isEqualTo(VerificationStatus.PENDING);
        assertThat(current.getVerificationDocumentPublicId()).isEqualTo("studentpg/owner-verifications/doc-B");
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
            String pendingRef = VerificationDocumentRef.compute(
                    afterSubmit.getId(), afterSubmit.getVerificationDocumentPublicId(), afterSubmit.getVerificationSubmittedAt());

            CountDownLatch reviewLatch = new CountDownLatch(1);
            AtomicInteger reviewWins = new AtomicInteger();
            AtomicInteger reviewConflicts = new AtomicInteger();
            Future<?> r1 = pool.submit(() -> {
                authAs("admin1@studentpg.in", "ADMIN");
                try {
                    reviewLatch.await();
                    adminService.approveOwnerVerification(owner.getId(), pendingRef);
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
                    adminService.rejectOwnerVerification(owner.getId(), "Blurry Aadhaar copy", pendingRef);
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

    @Test
    void pgOptimisticLockingRejectsStaleWritesAndSupportsLegacyMissingOrNullVersion() {
        // 1. New PG starts at version 0 and increments on update.
        PG created = pgRepository.save(pg(List.of(img("v1"), img("v2"), img("v3"))));
        assertThat(created.getVersion()).isEqualTo(0L);

        PG readerA = pgRepository.findById(created.getId()).orElseThrow();
        PG readerB = pgRepository.findById(created.getId()).orElseThrow();
        readerA.setPgName("Winner Edit");
        PG savedA = pgRepository.save(readerA);
        assertThat(savedA.getVersion()).isEqualTo(1L);

        readerB.setPgName("Stale Edit");
        assertThatThrownBy(() -> pgRepository.save(readerB))
                .isInstanceOf(OptimisticLockingFailureException.class);
        assertThat(pgRepository.findById(created.getId()).orElseThrow().getPgName()).isEqualTo("Winner Edit");

        // 2. Legacy doc with missing version field (plus concurrent stale save check)
        mongoTemplate.insert(new Document("_id", "pg-ver-missing")
                .append("pgName", "Legacy No Version")
                .append("city", "Bhopal")
                .append("approvalStatus", "PENDING")
                .append("rent", new BigDecimal("5000")), "pgs");
        PG legacyMissing = pgRepository.findById("pg-ver-missing").orElseThrow();
        PG legacyMissingStale = pgRepository.findById("pg-ver-missing").orElseThrow();
        assertThat(legacyMissing.getVersion()).isNull();
        legacyMissing.setPgName("Legacy Missing Updated");
        PG savedLegacyMissing = pgRepository.save(legacyMissing);
        assertThat(savedLegacyMissing.getVersion()).isEqualTo(0L);
        assertThat(pgRepository.findById("pg-ver-missing").orElseThrow().getPgName()).isEqualTo("Legacy Missing Updated");
        legacyMissingStale.setPgName("Legacy Missing Stale");
        assertThatThrownBy(() -> pgRepository.save(legacyMissingStale))
                .isInstanceOf(OptimisticLockingFailureException.class);
        assertThat(pgRepository.findById("pg-ver-missing").orElseThrow().getPgName()).isEqualTo("Legacy Missing Updated");

        // 3. Legacy doc with explicit null version field
        mongoTemplate.insert(new Document("_id", "pg-ver-null")
                .append("pgName", "Legacy Null Version")
                .append("version", null)
                .append("city", "Bhopal")
                .append("approvalStatus", "PENDING")
                .append("rent", new BigDecimal("5500")), "pgs");
        PG legacyNull = pgRepository.findById("pg-ver-null").orElseThrow();
        assertThat(legacyNull.getVersion()).isNull();
        legacyNull.setPgName("Legacy Null Updated");
        PG savedLegacyNull = pgRepository.save(legacyNull);
        assertThat(savedLegacyNull.getVersion()).isEqualTo(0L);
        assertThat(pgRepository.findById("pg-ver-null").orElseThrow().getPgName()).isEqualTo("Legacy Null Updated");
    }

    @Test
    void concurrentAdminApproveAndRejectRespectOptimisticLocking() throws Exception {
        PG pending = pg(List.of(img("m1"), img("m2"), img("m3")));
        pending.setApprovalStatus(ApprovalStatus.PENDING);
        PG saved = pgRepository.save(pending);

        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger wins = new AtomicInteger();
        AtomicInteger conflicts = new AtomicInteger();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> f1 = pool.submit(() -> {
                authAs("admin1@studentpg.in", "ADMIN");
                try {
                    start.await();
                    adminService.approvePG(saved.getId(), com.studentpg.common.util.PGVersionToken.Expectation.numeric(saved.getVersion()));
                    wins.incrementAndGet();
                } catch (ConflictException | OptimisticLockingFailureException | IllegalStateException ex) {
                    conflicts.incrementAndGet();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    SecurityContextHolder.clearContext();
                }
            });
            Future<?> f2 = pool.submit(() -> {
                authAs("admin2@studentpg.in", "ADMIN");
                try {
                    start.await();
                    adminService.rejectPG(saved.getId(), "Missing details", com.studentpg.common.util.PGVersionToken.Expectation.numeric(saved.getVersion()));
                    wins.incrementAndGet();
                } catch (ConflictException | OptimisticLockingFailureException | IllegalStateException ex) {
                    conflicts.incrementAndGet();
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

        assertThat(wins.get()).isEqualTo(1);
        assertThat(conflicts.get()).isEqualTo(1);
        PG after = pgRepository.findById(saved.getId()).orElseThrow();
        assertThat(after.getApprovalStatus()).isIn(ApprovalStatus.APPROVED, ApprovalStatus.REJECTED);
        assertThat(after.getVersion()).isEqualTo(1L);
    }

    @Test
    void ownerAndAdminEditRejectMissingVersionOnVersionedPgAndAllowLegacyNullVersion() {
        Owner owner = saveOwner("ver.owner@example.com", VerificationStatus.NOT_VERIFIED);
        PG existing = pg(List.of(img("vo1"), img("vo2"), img("vo3")));
        existing.setOwnerId(owner.getId());
        PG saved = pgRepository.save(existing);
        assertThat(saved.getVersion()).isEqualTo(0L);

        authAs(owner.getEmail(), "OWNER");
        PG missingVerOwner = pg(List.of(img("vo1"), img("vo2"), img("vo3")));
        missingVerOwner.setPgName("Owner No Version");
        assertThatThrownBy(() -> pgService.updatePG(saved.getId(), missingVerOwner))
                .isInstanceOf(ConflictException.class);

        authAs("admin@studentpg.in", "ADMIN");
        PG missingVerAdmin = pg(List.of(img("vo1"), img("vo2"), img("vo3")));
        missingVerAdmin.setPgName("Admin No Version");
        assertThatThrownBy(() -> adminService.updatePG(saved.getId(), missingVerAdmin))
                .isInstanceOf(ConflictException.class);

        // Legacy PG without version accepts null version once, then enforces version=0L on subsequent edits.
        mongoTemplate.insert(new Document("_id", "pg-legacy-edit")
                .append("ownerId", owner.getId())
                .append("pgName", "Legacy PG")
                .append("city", "Bhopal")
                .append("state", "MP")
                .append("address", "MP Nagar")
                .append("landmark", "Zone 1")
                .append("pincode", "462011")
                .append("rent", new BigDecimal("6000"))
                .append("approvalStatus", "APPROVED")
                .append("images", List.of(
                        new Document("publicId", "studentpg/l1").append("url", img("l1").getUrl()),
                        new Document("publicId", "studentpg/l2").append("url", img("l2").getUrl()),
                        new Document("publicId", "studentpg/l3").append("url", img("l3").getUrl())
                )), "pgs");

        // Legacy PG without version rejects omitted version and requires explicit "legacy" token once, then enforces version=0L.
        authAs(owner.getEmail(), "OWNER");
        PG firstLegacyEdit = pg(List.of(img("l1"), img("l2"), img("l3")));
        firstLegacyEdit.setPgName("Legacy PG Updated");
        assertThatThrownBy(() -> pgService.updatePG("pg-legacy-edit", firstLegacyEdit))
                .isInstanceOf(ConflictException.class);
        pgService.updatePG("pg-legacy-edit", firstLegacyEdit, "legacy");
        assertThat(pgRepository.findById("pg-legacy-edit").orElseThrow().getVersion()).isEqualTo(0L);

        assertThatThrownBy(() -> pgService.updatePG("pg-legacy-edit", firstLegacyEdit, "legacy"))
                .isInstanceOf(ConflictException.class);

        PG secondMissingVerEdit = pg(List.of(img("l1"), img("l2"), img("l3")));
        secondMissingVerEdit.setPgName("Should Fail Without Version");
        assertThatThrownBy(() -> pgService.updatePG("pg-legacy-edit", secondMissingVerEdit))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void concurrentDeleteEditAndImageReplaceRespectVersionAndPreserveReferencedAssets() throws Exception {
        Owner owner = saveOwner("del.race@example.com", VerificationStatus.NOT_VERIFIED);
        PG created = pg(List.of(img("dr1"), img("dr2"), img("dr3")));
        created.setOwnerId(owner.getId());
        PG saved = pgRepository.save(created);

        // 1. Stale deletePG after edit must fail with OptimisticLockingFailureException and never delete Cloudinary assets.
        PG staleCopy = pgRepository.findById(saved.getId()).orElseThrow();
        PG editorCopy = pgRepository.findById(saved.getId()).orElseThrow();
        editorCopy.setPgName("Concurrent Edit Winner");
        pgRepository.save(editorCopy);
        assertThatThrownBy(() -> pgRepository.delete(staleCopy))
                .isInstanceOf(OptimisticLockingFailureException.class);
        assertThat(pgRepository.findById(saved.getId())).isPresent();
        org.mockito.Mockito.verify(cloudinaryService, org.mockito.Mockito.never()).deleteImage(org.mockito.ArgumentMatchers.anyString());

        // 2. Concurrent owner deletePG vs owner updatePG
        PG fresh = pgRepository.findById(saved.getId()).orElseThrow();
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger wins = new AtomicInteger();
        AtomicInteger conflicts = new AtomicInteger();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> fDel = pool.submit(() -> {
                authAs(owner.getEmail(), "OWNER");
                try {
                    start.await();
                    pgService.deletePG(fresh.getId(), String.valueOf(fresh.getVersion()));
                    wins.incrementAndGet();
                } catch (ConflictException | OptimisticLockingFailureException | com.studentpg.common.exception.ResourceNotFoundException ex) {
                    conflicts.incrementAndGet();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    SecurityContextHolder.clearContext();
                }
            });
            Future<?> fEdit = pool.submit(() -> {
                authAs(owner.getEmail(), "OWNER");
                try {
                    PG edit = pg(List.of(img("dr1"), img("dr2"), img("dr3")));
                    edit.setVersion(fresh.getVersion());
                    edit.setPgName("Race Edit");
                    start.await();
                    pgService.updatePG(fresh.getId(), edit);
                    wins.incrementAndGet();
                } catch (OptimisticLockingFailureException | ConflictException | com.studentpg.common.exception.ResourceNotFoundException ex) {
                    conflicts.incrementAndGet();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    SecurityContextHolder.clearContext();
                }
            });
            start.countDown();
            fDel.get();
            fEdit.get();
        } finally {
            pool.shutdownNow();
        }
        if (wins.get() == 2) {
            // Linearizable serial execution (edit completed before delete loaded the PG).
            assertThat(conflicts.get()).isZero();
            assertThat(pgRepository.findById(fresh.getId())).isEmpty();
        } else {
            assertThat(wins.get()).isEqualTo(1);
            assertThat(conflicts.get()).isEqualTo(1);
        }

        // 3. Stale replaceImage after deleteImage must fail cleanly and preserve old asset.
        PG imgPg = pg(List.of(img("ir1"), img("ir2"), img("ir3")));
        imgPg.setOwnerId(owner.getId());
        PG savedImgPg = pgRepository.save(imgPg);
        PG staleReplacer = pgRepository.findById(savedImgPg.getId()).orElseThrow();
        authAs(owner.getEmail(), "OWNER");
        pgService.deleteImage(savedImgPg.getId(), "studentpg/ir3", String.valueOf(savedImgPg.getVersion()));
        staleReplacer.setImages(List.of(img("ir-new"), img("ir2"), img("ir3")));
        assertThatThrownBy(() -> pgRepository.save(staleReplacer))
                .isInstanceOf(OptimisticLockingFailureException.class);
        PG afterConflict = pgRepository.findById(savedImgPg.getId()).orElseThrow();
        assertThat(afterConflict.getImages()).extracting(PGImage::getPublicId)
                .containsExactly("studentpg/ir1", "studentpg/ir2");
    }

    @Test
    void authoritativeMetadataPersistedOnUploadAndEnforcedOnRealMongoAttach() throws Exception {
        Owner owner = saveOwner("meta.owner@example.com", VerificationStatus.NOT_VERIFIED);
        authAs(owner.getEmail(), "OWNER");
        java.awt.image.BufferedImage bi = new java.awt.image.BufferedImage(10, 10, java.awt.image.BufferedImage.TYPE_INT_RGB);
        java.io.ByteArrayOutputStream png = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(bi, "png", png);
        MockMultipartFile file = new MockMultipartFile("image", "room.png", "image/png", png.toByteArray());

        when(cloudinaryService.uploadImageWithMetadata(any())).thenReturn(
                new CloudinaryService.UploadedPgImage(
                        "studentpg/auth-1",
                        "https://res.cloudinary.com/demo/image/upload/v100/studentpg/auth-1.png",
                        "png",
                        "image"
                ));
        PGImage uploaded = pgService.uploadSingleImage(file);
        UnassignedImageUpload persisted = unassignedRepo.findByPublicId("studentpg/auth-1").orElseThrow();
        assertThat(persisted.getUrl()).isEqualTo(uploaded.getUrl());
        assertThat(persisted.getFormat()).isEqualTo("png");
        assertThat(persisted.getResourceType()).isEqualTo("image");

        unassignedRepo.saveAll(List.of(
                ownedUpload("auth-2", owner.getId()),
                ownedUpload("auth-3", owner.getId())
        ));

        // Tampered version and extension fail closed and leave ownership record intact
        assertThatThrownBy(() -> pgService.addPG(pg(List.of(
                new PGImage("studentpg/auth-1", "https://res.cloudinary.com/demo/image/upload/v999/studentpg/auth-1.png"),
                img("auth-2"), img("auth-3")))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(unassignedRepo.findByPublicId("studentpg/auth-1")).isPresent();

        assertThatThrownBy(() -> pgService.addPG(pg(List.of(
                new PGImage("studentpg/auth-1", "https://res.cloudinary.com/demo/image/upload/v100/studentpg/auth-1.jpg"),
                img("auth-2"), img("auth-3")))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(unassignedRepo.findByPublicId("studentpg/auth-1")).isPresent();

        // Legacy unassigned record without metadata fails closed and preserves record
        mongoTemplate.insert(new Document("publicId", "studentpg/legacy-no-meta")
                .append("ownerId", owner.getId())
                .append("uploadedAt", Instant.now()), "unassigned_image_uploads");
        assertThatThrownBy(() -> pgService.addPG(pg(List.of(
                img("legacy-no-meta"), img("auth-2"), img("auth-3")))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("missing verification metadata");
        assertThat(unassignedRepo.findByPublicId("studentpg/legacy-no-meta")).isPresent();

        // Valid attach succeeds, persists authoritative metadata, and removes ownership records atomically
        pgService.addPG(pg(List.of(uploaded, img("auth-2"), img("auth-3"))));
        PG saved = pgRepository.findByOwnerId(owner.getId()).get(0);
        assertThat(saved.getImages()).extracting(PGImage::getUrl)
                .containsExactly(uploaded.getUrl(), img("auth-2").getUrl(), img("auth-3").getUrl());
        assertThat(unassignedRepo.findByPublicId("studentpg/auth-1")).isEmpty();
    }
}
