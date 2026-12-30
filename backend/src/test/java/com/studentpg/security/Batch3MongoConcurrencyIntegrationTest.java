package com.studentpg.security;

import com.studentpg.common.exception.ConflictException;
import com.studentpg.common.util.PGVersionToken;
import com.studentpg.infrastructure.cloudinary.CloudinaryService;
import com.studentpg.modules.admin.service.AdminService;
import com.studentpg.modules.owner.entity.Owner;
import com.studentpg.modules.owner.entity.VerificationStatus;
import com.studentpg.modules.owner.repository.OwnerRepository;
import com.studentpg.modules.pg.entity.ApprovalStatus;
import com.studentpg.modules.pg.entity.Category;
import com.studentpg.modules.pg.entity.Gender;
import com.studentpg.modules.pg.entity.PG;
import com.studentpg.modules.pg.entity.PGImage;
import com.studentpg.modules.pg.entity.PropertyType;
import com.studentpg.modules.pg.entity.RoomPriceEntry;
import com.studentpg.modules.pg.entity.RoomType;
import com.studentpg.modules.pg.entity.UnassignedImageUpload;
import com.studentpg.modules.pg.repository.PGRepository;
import com.studentpg.modules.pg.repository.UnassignedImageUploadRepository;
import com.studentpg.modules.pg.service.FeaturedPgLockService;
import com.studentpg.modules.pg.service.PGService;
import com.studentpg.modules.search.service.SearchService;
import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.data.mongo.DataMongoTest;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.mongodb.MongoTransactionManager;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Real local MongoDB replica-set integration & concurrency tests for Batch 3
 * (B3-01, B3-02, B3-03 backend search consistency, B3-05, B3-06 Option B singleton lock).
 */
@DataMongoTest
@ActiveProfiles("test")
class Batch3MongoConcurrencyIntegrationTest {

    private static final String CLOUD_NAME = "demo";

    @Autowired private MongoTemplate mongoTemplate;
    @Autowired private PGRepository pgRepository;
    @Autowired private OwnerRepository ownerRepository;
    @Autowired private UnassignedImageUploadRepository unassignedRepo;

    private CloudinaryService cloudinaryService;
    private MongoTransactionManager txManager;
    private FeaturedPgLockService lockServiceA;
    private FeaturedPgLockService lockServiceB;
    private PGService pgService;
    private AdminService adminServiceA;
    private AdminService adminServiceB;
    private SearchService searchService;

    @BeforeEach
    void setUp() {
        mongoTemplate.dropCollection("pgs");
        mongoTemplate.dropCollection("owners");
        mongoTemplate.dropCollection("unassigned_image_uploads");
        mongoTemplate.dropCollection(FeaturedPgLockService.COLLECTION_NAME);

        mongoTemplate.createCollection("pgs");
        mongoTemplate.createCollection("owners");
        mongoTemplate.createCollection("unassigned_image_uploads");
        mongoTemplate.createCollection(FeaturedPgLockService.COLLECTION_NAME);
        mongoTemplate.insert(
                new Document("_id", FeaturedPgLockService.LOCK_ID).append("rev", 0L),
                FeaturedPgLockService.COLLECTION_NAME
        );

        cloudinaryService = mock(CloudinaryService.class);
        when(cloudinaryService.getCloudName()).thenReturn(CLOUD_NAME);

        txManager = new MongoTransactionManager(mongoTemplate.getMongoDatabaseFactory());
        lockServiceA = new FeaturedPgLockService(mongoTemplate, txManager);
        lockServiceB = new FeaturedPgLockService(mongoTemplate, txManager);

        pgService = new PGService(pgRepository, ownerRepository, cloudinaryService, unassignedRepo, mongoTemplate, lockServiceA);
        adminServiceA = new AdminService(pgRepository, ownerRepository, cloudinaryService, mongoTemplate, unassignedRepo, lockServiceA);
        adminServiceB = new AdminService(pgRepository, ownerRepository, cloudinaryService, mongoTemplate, unassignedRepo, lockServiceB);

        searchService = new SearchService();
        ReflectionTestUtils.setField(searchService, "mongoTemplate", mongoTemplate);
        ReflectionTestUtils.setField(searchService, "ownerRepository", ownerRepository);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private void authAs(String email, String role) {
        TestingAuthenticationToken auth = new TestingAuthenticationToken(email, "pw", "ROLE_" + role);
        auth.setAuthenticated(true);
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    private Owner saveOwner(String email, VerificationStatus status, boolean active) {
        Owner owner = new Owner();
        owner.setName("Owner " + email);
        owner.setEmail(email);
        owner.setPassword("hashed");
        owner.setRole("OWNER");
        owner.setActive(active);
        owner.setEmailVerified(true);
        owner.setVerificationStatus(status);
        return ownerRepository.save(owner);
    }

    private PGImage img(String suffix) {
        String pid = "studentpg/" + suffix;
        return new PGImage(pid, "https://res.cloudinary.com/" + CLOUD_NAME + "/image/upload/v1/" + pid + ".jpg");
    }

    private PG basePg(String ownerId, String name, String landmark, List<PGImage> images) {
        PG pg = new PG();
        pg.setOwnerId(ownerId);
        pg.setPgName(name);
        pg.setDescription("Clean student PG");
        pg.setAddress("Plot 10, " + landmark);
        pg.setLandmark(landmark);
        pg.setCity("Bhopal");
        pg.setState("Madhya Pradesh");
        pg.setPincode("462011");
        pg.setCategory(Category.BOYS);
        pg.setGender(Gender.MALE);
        pg.setPropertyType(PropertyType.PG);
        pg.setRoomType(RoomType.DOUBLE);
        pg.setRoomPricing(new ArrayList<>(List.of(
                new RoomPriceEntry(RoomType.SINGLE, new BigDecimal("8000")),
                new RoomPriceEntry(RoomType.DOUBLE, new BigDecimal("5000"))
        )));
        pg.setRent(new BigDecimal("5000"));
        pg.setSecurityDeposit(new BigDecimal("10000"));
        pg.setNoticePeriod("1 Month");
        pg.setFoodAvailable(true);
        pg.setWifiAvailable(true);
        pg.setImages(new ArrayList<>(images));
        pg.setApprovalStatus(ApprovalStatus.APPROVED);
        pg.setPublished(true);
        return pg;
    }

    private byte[] validPngBytes() throws Exception {
        BufferedImage bi = new BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(bi, "png", out);
        return out.toByteArray();
    }

    @Test
    void unchangedImagesEquivalentBigDecimalAndReorderedRoomPricingKeepApprovalWhileRealChangesResetAndUnfeature() {
        Owner owner = saveOwner("eq.owner@example.com", VerificationStatus.VERIFIED, true);
        PG saved = pgRepository.save(basePg(owner.getId(), "Harmony PG", "MP Nagar",
                List.of(img("eq1"), img("eq2"), img("eq3"))));
        authAs("admin@studentpg.in", "ADMIN");
        PG featured = adminServiceA.setFeatured(saved.getId(), true, PGVersionToken.Expectation.numeric(saved.getVersion()));
        assertThat(featured.isFeatured()).isTrue();

        authAs(owner.getEmail(), "OWNER");
        // No-op edit with fresh PGImage instances, 5000.00 / 10000.00 scale, and reversed roomPricing order.
        PG noOp = basePg(owner.getId(), "Harmony PG", "MP Nagar",
                List.of(img("eq1"), img("eq2"), img("eq3")));
        noOp.setRent(new BigDecimal("5000.00"));
        noOp.setSecurityDeposit(new BigDecimal("10000.00"));
        noOp.setRoomPricing(List.of(
                new RoomPriceEntry(RoomType.DOUBLE, new BigDecimal("5000.00")),
                new RoomPriceEntry(RoomType.SINGLE, new BigDecimal("8000.00"))
        ));
        noOp.setVersion(featured.getVersion());

        String noOpMsg = pgService.updatePG(saved.getId(), noOp, String.valueOf(featured.getVersion()));
        assertThat(noOpMsg).isEqualTo("No changes detected. PG status remains unchanged.");
        PG afterNoOp = pgRepository.findById(saved.getId()).orElseThrow();
        assertThat(afterNoOp.getApprovalStatus()).isEqualTo(ApprovalStatus.APPROVED);
        assertThat(afterNoOp.isFeatured()).isTrue();

        // Reordering images MUST trigger moderation and atomically clear featured status.
        PG reordered = basePg(owner.getId(), "Harmony PG", "MP Nagar",
                List.of(img("eq2"), img("eq1"), img("eq3")));
        reordered.setVersion(afterNoOp.getVersion());
        String reorderedMsg = pgService.updatePG(saved.getId(), reordered, String.valueOf(afterNoOp.getVersion()));
        assertThat(reorderedMsg).isEqualTo("PG updated successfully. Waiting for admin approval.");
        PG afterReorder = pgRepository.findById(saved.getId()).orElseThrow();
        assertThat(afterReorder.getApprovalStatus()).isEqualTo(ApprovalStatus.PENDING);
        assertThat(afterReorder.isFeatured()).isFalse();
        assertThat(afterReorder.getFeaturedUntil()).isNull();

        // Reapproval must NOT automatically re-feature.
        authAs("admin@studentpg.in", "ADMIN");
        adminServiceA.approvePG(saved.getId(), PGVersionToken.Expectation.numeric(afterReorder.getVersion()));
        PG afterReapprove = pgRepository.findById(saved.getId()).orElseThrow();
        assertThat(afterReapprove.getApprovalStatus()).isEqualTo(ApprovalStatus.APPROVED);
        assertThat(afterReapprove.isFeatured()).isFalse();

        // Normalized location (lat/lng) change triggers PENDING and invalid lat/lng is rejected.
        authAs(owner.getEmail(), "OWNER");
        PG badLoc = basePg(owner.getId(), "Harmony PG", "MP Nagar",
                List.of(img("eq2"), img("eq1"), img("eq3")));
        badLoc.setLatitude(999.0);
        badLoc.setLongitude(77.4);
        badLoc.setVersion(afterReapprove.getVersion());
        assertThatThrownBy(() -> pgService.updatePG(saved.getId(), badLoc, String.valueOf(afterReapprove.getVersion())))
                .isInstanceOf(IllegalArgumentException.class);

        PG realLoc = basePg(owner.getId(), "Harmony PG", "MP Nagar",
                List.of(img("eq2"), img("eq1"), img("eq3")));
        realLoc.setLatitude(23.2332);
        realLoc.setLongitude(77.4343);
        realLoc.setVersion(afterReapprove.getVersion());
        pgService.updatePG(saved.getId(), realLoc, String.valueOf(afterReapprove.getVersion()));
        assertThat(pgRepository.findById(saved.getId()).orElseThrow().getApprovalStatus()).isEqualTo(ApprovalStatus.PENDING);
    }

    @Test
    void tenConcurrentFeatureRequestsAcrossTwoServiceInstancesProduceExactlyOneWinnerAtSixCap() throws Exception {
        Owner verified = saveOwner("cap.owner@example.com", VerificationStatus.VERIFIED, true);
        List<PG> existingFeatured = new ArrayList<>();
        for (int i = 1; i <= 5; i++) {
            PG pg = basePg(verified.getId(), "Featured " + i, "MP Nagar",
                    List.of(img("f" + i + "a"), img("f" + i + "b"), img("f" + i + "c")));
            pg.setFeatured(true);
            existingFeatured.add(pgRepository.save(pg));
        }

        List<PG> candidates = new ArrayList<>();
        for (int i = 1; i <= 10; i++) {
            PG pg = basePg(verified.getId(), "Candidate " + i, "Kolar Road",
                    List.of(img("c" + i + "a"), img("c" + i + "b"), img("c" + i + "c")));
            candidates.add(pgRepository.save(pg));
        }

        CountDownLatch ready = new CountDownLatch(10);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger winners = new AtomicInteger();
        AtomicInteger conflicts = new AtomicInteger();
        List<Throwable> unexpected = new ArrayList<>();
        ExecutorService pool = Executors.newFixedThreadPool(10);
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < 10; i++) {
                PG candidate = candidates.get(i);
                AdminService instance = (i % 2 == 0) ? adminServiceA : adminServiceB;
                futures.add(pool.submit(() -> {
                    authAs("admin@studentpg.in", "ADMIN");
                    ready.countDown();
                    try {
                        start.await();
                        instance.setFeatured(candidate.getId(), true, PGVersionToken.Expectation.numeric(candidate.getVersion()));
                        winners.incrementAndGet();
                    } catch (ConflictException ex) {
                        conflicts.incrementAndGet();
                    } catch (Throwable t) {
                        synchronized (unexpected) {
                            unexpected.add(t);
                        }
                    } finally {
                        SecurityContextHolder.clearContext();
                    }
                }));
            }
            ready.await();
            start.countDown();
            for (Future<?> f : futures) {
                f.get();
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(unexpected).isEmpty();
        assertThat(winners.get()).isEqualTo(1);
        assertThat(conflicts.get()).isEqualTo(9);
        assertThat(mongoTemplate.count(Query.query(Criteria.where("isFeatured").is(true)), PG.class)).isEqualTo(6L);
        assertThat(existingFeatured).hasSize(5);

        // Idempotent re-feature of an already featured PG does NOT consume additional capacity.
        authAs("admin@studentpg.in", "ADMIN");
        PG already = pgRepository.findById(existingFeatured.get(0).getId()).orElseThrow();
        PG reFeatured = adminServiceA.setFeatured(already.getId(), true, PGVersionToken.Expectation.numeric(already.getVersion()));
        assertThat(reFeatured.isFeatured()).isTrue();
        assertThat(mongoTemplate.count(Query.query(Criteria.where("isFeatured").is(true)), PG.class)).isEqualTo(6L);
    }

    @Test
    void concurrentCreateUpdateFeatureUnfeatureAndDeleteNeverExceedSix() throws Exception {
        Owner verified = saveOwner("mix.owner@example.com", VerificationStatus.VERIFIED, true);
        for (int i = 1; i <= 5; i++) {
            PG pg = basePg(verified.getId(), "Seed " + i, "MP Nagar",
                    List.of(img("s" + i + "a"), img("s" + i + "b"), img("s" + i + "c")));
            pg.setFeatured(true);
            pgRepository.save(pg);
        }
        PG unfeatureTarget = pgRepository.findAll().get(0);
        PG deleteTarget = pgRepository.findAll().get(1);
        PG updateTarget = pgRepository.save(basePg(verified.getId(), "Update Target", "Indrapuri",
                List.of(img("ut1"), img("ut2"), img("ut3"))));
        PG featureTarget = pgRepository.save(basePg(verified.getId(), "Feature Target", "Indrapuri",
                List.of(img("ft1"), img("ft2"), img("ft3"))));

        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(5);
        List<Future<?>> futures = new ArrayList<>();
        try {
            futures.add(pool.submit(() -> {
                authAs("admin@studentpg.in", "ADMIN");
                try {
                    start.await();
                    PG newFeatured = basePg(verified.getId(), "Created Featured", "MP Nagar", List.of());
                    newFeatured.setFeatured(true);
                    adminServiceA.createPG(newFeatured);
                } catch (ConflictException | IllegalStateException ignored) {
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    SecurityContextHolder.clearContext();
                }
            }));
            futures.add(pool.submit(() -> {
                authAs("admin@studentpg.in", "ADMIN");
                try {
                    start.await();
                    PG req = basePg(verified.getId(), "Update Target Featured", "Indrapuri",
                            List.of(img("ut1"), img("ut2"), img("ut3")));
                    req.setFeatured(true);
                    req.setVersion(updateTarget.getVersion());
                    adminServiceB.updatePG(updateTarget.getId(), req);
                } catch (ConflictException | IllegalStateException ignored) {
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    SecurityContextHolder.clearContext();
                }
            }));
            futures.add(pool.submit(() -> {
                authAs("admin@studentpg.in", "ADMIN");
                try {
                    start.await();
                    adminServiceA.setFeatured(featureTarget.getId(), true, PGVersionToken.Expectation.numeric(featureTarget.getVersion()));
                } catch (ConflictException | IllegalStateException ignored) {
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    SecurityContextHolder.clearContext();
                }
            }));
            futures.add(pool.submit(() -> {
                authAs("admin@studentpg.in", "ADMIN");
                try {
                    start.await();
                    adminServiceB.setFeatured(unfeatureTarget.getId(), false, PGVersionToken.Expectation.numeric(unfeatureTarget.getVersion()));
                } catch (ConflictException | IllegalStateException ignored) {
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    SecurityContextHolder.clearContext();
                }
            }));
            futures.add(pool.submit(() -> {
                authAs("admin@studentpg.in", "ADMIN");
                try {
                    start.await();
                    adminServiceA.deletePG(deleteTarget.getId(), String.valueOf(deleteTarget.getVersion()));
                } catch (ConflictException | IllegalStateException ignored) {
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    SecurityContextHolder.clearContext();
                }
            }));
            start.countDown();
            for (Future<?> f : futures) {
                f.get();
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(mongoTemplate.count(Query.query(Criteria.where("isFeatured").is(true)), PG.class))
                .isLessThanOrEqualTo(6L);
    }

    @Test
    void eligibilityReleaseRollbackAndMissingLockBehaviorAreStrictlyEnforced() {
        Owner verified = saveOwner("elig.owner@example.com", VerificationStatus.VERIFIED, true);
        Owner unverified = saveOwner("unver.owner@example.com", VerificationStatus.PENDING, true);
        Owner inactive = saveOwner("inact.owner@example.com", VerificationStatus.VERIFIED, false);

        PG pendingPg = basePg(verified.getId(), "Pending PG", "MP Nagar", List.of(img("ep1"), img("ep2"), img("ep3")));
        pendingPg.setApprovalStatus(ApprovalStatus.PENDING);
        pendingPg = pgRepository.save(pendingPg);

        PG unpublishedPg = basePg(verified.getId(), "Unpub PG", "MP Nagar", List.of(img("eu1"), img("eu2"), img("eu3")));
        unpublishedPg.setPublished(false);
        unpublishedPg = pgRepository.save(unpublishedPg);

        PG unverOwnerPg = pgRepository.save(basePg(unverified.getId(), "Unver Owner PG", "MP Nagar",
                List.of(img("eo1"), img("eo2"), img("eo3"))));
        PG inactiveOwnerPg = pgRepository.save(basePg(inactive.getId(), "Inactive Owner PG", "MP Nagar",
                List.of(img("ei1"), img("ei2"), img("ei3"))));

        authAs("admin@studentpg.in", "ADMIN");
        PG pRef = pendingPg;
        PG uRef = unpublishedPg;
        PG vRef = unverOwnerPg;
        PG iRef = inactiveOwnerPg;
        assertThatThrownBy(() -> adminServiceA.setFeatured(pRef.getId(), true, PGVersionToken.Expectation.numeric(pRef.getVersion())))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> adminServiceA.setFeatured(uRef.getId(), true, PGVersionToken.Expectation.numeric(uRef.getVersion())))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> adminServiceA.setFeatured(vRef.getId(), true, PGVersionToken.Expectation.numeric(vRef.getVersion())))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> adminServiceA.setFeatured(iRef.getId(), true, PGVersionToken.Expectation.numeric(iRef.getVersion())))
                .isInstanceOf(IllegalStateException.class);

        // Rejecting a pending PG that somehow had isFeatured=true releases featured flag atomically.
        pendingPg.setFeatured(true);
        pendingPg.setFeaturedUntil(Instant.now().plusSeconds(3600));
        pendingPg = pgRepository.save(pendingPg);
        adminServiceA.rejectPG(pendingPg.getId(), "Incomplete documentation", PGVersionToken.Expectation.numeric(pendingPg.getVersion()));
        PG afterReject = pgRepository.findById(pendingPg.getId()).orElseThrow();
        assertThat(afterReject.isFeatured()).isFalse();
        assertThat(afterReject.getFeaturedUntil()).isNull();

        // Unpublishing clears featured; republishing does NOT auto-restore featured.
        PG eligible = pgRepository.save(basePg(verified.getId(), "Pub Cycle PG", "MP Nagar",
                List.of(img("pc1"), img("pc2"), img("pc3"))));
        eligible = adminServiceA.setFeatured(eligible.getId(), true, PGVersionToken.Expectation.numeric(eligible.getVersion()));
        assertThat(eligible.isFeatured()).isTrue();
        eligible = adminServiceA.setPublished(eligible.getId(), false, PGVersionToken.Expectation.numeric(eligible.getVersion()));
        assertThat(eligible.isFeatured()).isFalse();
        eligible = adminServiceA.setPublished(eligible.getId(), true, PGVersionToken.Expectation.numeric(eligible.getVersion()));
        assertThat(eligible.isFeatured()).isFalse();

        // Transaction rollback preserves singleton lock rev and PG state.
        long revBefore = mongoTemplate.findById(FeaturedPgLockService.LOCK_ID, Document.class,
                FeaturedPgLockService.COLLECTION_NAME).getLong("rev");
        PG rollbackPg = eligible;
        assertThatThrownBy(() -> lockServiceA.executeInFeaturedTransaction(mt -> {
            mt.save(rollbackPg);
            throw new IllegalStateException("forced rollback");
        })).isInstanceOf(IllegalStateException.class).hasMessage("forced rollback");
        long revAfter = mongoTemplate.findById(FeaturedPgLockService.LOCK_ID, Document.class,
                FeaturedPgLockService.COLLECTION_NAME).getLong("rev");
        assertThat(revAfter).isEqualTo(revBefore);

        // Missing singleton lock document fails closed.
        mongoTemplate.remove(Query.query(Criteria.where("_id").is(FeaturedPgLockService.LOCK_ID)),
                FeaturedPgLockService.COLLECTION_NAME);
        PG eligibleRef = eligible;
        assertThatThrownBy(() -> adminServiceA.setFeatured(eligibleRef.getId(), true, PGVersionToken.Expectation.numeric(eligibleRef.getVersion())))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("not initialized");
    }

    @Test
    void staleImageAndDeleteMutationsSkipCloudinaryAndSearchHonorsCityLocalityAndVisibilityGates() throws Exception {
        Owner verified = saveOwner("stale.owner@example.com", VerificationStatus.VERIFIED, true);
        Owner unverified = saveOwner("hidden.owner@example.com", VerificationStatus.NOT_VERIFIED, true);

        PG pg = pgRepository.save(basePg(verified.getId(), "Sunrise Residency", "MP Nagar",
                List.of(img("sr1"), img("sr2"), img("sr3"))));
        PG hiddenUnver = pgRepository.save(basePg(unverified.getId(), "Hidden MP Nagar PG", "MP Nagar",
                List.of(img("hu1"), img("hu2"), img("hu3"))));
        PG otherLocality = pgRepository.save(basePg(verified.getId(), "Kolar Residency", "Kolar Road",
                List.of(img("kr1"), img("kr2"), img("kr3"))));
        PG otherCity = basePg(verified.getId(), "Indore MP Nagar PG", "MP Nagar",
                List.of(img("ic1"), img("ic2"), img("ic3")));
        otherCity.setCity("Indore");
        pgRepository.save(otherCity);

        // Locality search with city=Bhopal + q="MP Nagar" + structured filter returns ONLY visible Bhopal MP Nagar PG.
        // Rent range params are intentionally omitted here because BigDecimal String->Decimal128 migration is excluded from Batch 3.
        Page<PG> found = searchService.searchWithFilters(
                "MP Nagar", "Bhopal", "BOYS", "MALE", null, null,
                true, true, null, null, "DOUBLE", null, null, PageRequest.of(0, 10)
        );
        assertThat(found.getContent()).extracting(PG::getId).containsExactly(pg.getId());
        assertThat(hiddenUnver.getId()).isNotIn(found.getContent().stream().map(PG::getId).toList());
        assertThat(otherLocality.getId()).isNotIn(found.getContent().stream().map(PG::getId).toList());

        // Stale image upload/replace/delete & PG delete cause zero Cloudinary calls.
        authAs(verified.getEmail(), "OWNER");
        MockMultipartFile file = new MockMultipartFile("image", "room.png", "image/png", validPngBytes());
        assertThatThrownBy(() -> pgService.uploadImages(pg.getId(), new org.springframework.web.multipart.MultipartFile[]{file}, "99"))
                .isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> pgService.replaceImage(pg.getId(), "studentpg/sr1", file, "99"))
                .isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> pgService.deleteImage(pg.getId(), "studentpg/sr1", "99"))
                .isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> pgService.deletePG(pg.getId(), "99"))
                .isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> pgService.deletePG(pg.getId(), null))
                .isInstanceOf(ConflictException.class);
        verify(cloudinaryService, never()).uploadImageWithMetadata(any());
        verify(cloudinaryService, never()).deleteImage(anyString());
        assertThat(pgRepository.findById(pg.getId())).isPresent();
    }

    @Test
    void imageMutationsResetApprovalAtomicallyReleaseFeaturedAndPreserveNonApprovedStatuses() throws Exception {
        Owner owner = saveOwner("imgmod.owner@example.com", VerificationStatus.VERIFIED, true);
        byte[] png = validPngBytes();
        MockMultipartFile file = new MockMultipartFile("image", "room.png", "image/png", png);

        when(cloudinaryService.uploadImageWithMetadata(any()))
                .thenReturn(new CloudinaryService.UploadedPgImage(
                        "studentpg/im-up-1",
                        "https://res.cloudinary.com/" + CLOUD_NAME + "/image/upload/v1/studentpg/im-up-1.png",
                        "png",
                        "image"
                ))
                .thenReturn(new CloudinaryService.UploadedPgImage(
                        "studentpg/im-rep-1",
                        "https://res.cloudinary.com/" + CLOUD_NAME + "/image/upload/v1/studentpg/im-rep-1.png",
                        "png",
                        "image"
                ));

        // 1. uploadImages on APPROVED + featured PG resets to PENDING and clears featured atomically.
        PG pgUpload = pgRepository.save(basePg(owner.getId(), "Upload Mod PG", "MP Nagar",
                List.of(img("iu1"), img("iu2"), img("iu3"))));
        authAs("admin@studentpg.in", "ADMIN");
        pgUpload = adminServiceA.setFeatured(pgUpload.getId(), true, PGVersionToken.Expectation.numeric(pgUpload.getVersion()));
        assertThat(pgUpload.isFeatured()).isTrue();

        authAs(owner.getEmail(), "OWNER");
        String uploadMsg = pgService.uploadImages(pgUpload.getId(), new org.springframework.web.multipart.MultipartFile[]{file},
                String.valueOf(pgUpload.getVersion()));
        assertThat(uploadMsg).isEqualTo("Images uploaded successfully. Waiting for admin approval.");
        PG afterUpload = pgRepository.findById(pgUpload.getId()).orElseThrow();
        assertThat(afterUpload.getApprovalStatus()).isEqualTo(ApprovalStatus.PENDING);
        assertThat(afterUpload.isFeatured()).isFalse();
        assertThat(afterUpload.getFeaturedUntil()).isNull();

        // 2. deleteImage on APPROVED + featured PG resets to PENDING and clears featured atomically.
        PG pgDelete = pgRepository.save(basePg(owner.getId(), "Delete Mod PG", "MP Nagar",
                List.of(img("id1"), img("id2"), img("id3"))));
        authAs("admin@studentpg.in", "ADMIN");
        pgDelete = adminServiceA.setFeatured(pgDelete.getId(), true, PGVersionToken.Expectation.numeric(pgDelete.getVersion()));

        authAs(owner.getEmail(), "OWNER");
        String deleteMsg = pgService.deleteImage(pgDelete.getId(), "studentpg/id3",
                String.valueOf(pgDelete.getVersion()));
        assertThat(deleteMsg).isEqualTo("Image deleted successfully. Waiting for admin approval.");
        PG afterDelete = pgRepository.findById(pgDelete.getId()).orElseThrow();
        assertThat(afterDelete.getApprovalStatus()).isEqualTo(ApprovalStatus.PENDING);
        assertThat(afterDelete.isFeatured()).isFalse();
        assertThat(afterDelete.getFeaturedUntil()).isNull();
        verify(cloudinaryService).deleteImage("studentpg/id3");

        // 3. replaceImage on APPROVED + featured PG resets to PENDING and clears featured atomically.
        PG pgReplace = pgRepository.save(basePg(owner.getId(), "Replace Mod PG", "MP Nagar",
                List.of(img("ir1"), img("ir2"), img("ir3"))));
        authAs("admin@studentpg.in", "ADMIN");
        pgReplace = adminServiceA.setFeatured(pgReplace.getId(), true, PGVersionToken.Expectation.numeric(pgReplace.getVersion()));

        authAs(owner.getEmail(), "OWNER");
        String replaceMsg = pgService.replaceImage(pgReplace.getId(), "studentpg/ir2", file,
                String.valueOf(pgReplace.getVersion()));
        assertThat(replaceMsg).isEqualTo("Image replaced successfully. Waiting for admin approval.");
        PG afterReplace = pgRepository.findById(pgReplace.getId()).orElseThrow();
        assertThat(afterReplace.getApprovalStatus()).isEqualTo(ApprovalStatus.PENDING);
        assertThat(afterReplace.isFeatured()).isFalse();
        assertThat(afterReplace.getFeaturedUntil()).isNull();
        verify(cloudinaryService).deleteImage("studentpg/ir2");

        // 4. REJECTED listing remains REJECTED after image deletion.
        PG rejectedPg = basePg(owner.getId(), "Rejected Img PG", "MP Nagar",
                List.of(img("rj1"), img("rj2"), img("rj3")));
        rejectedPg.setApprovalStatus(ApprovalStatus.REJECTED);
        rejectedPg.setPublished(false);
        rejectedPg.setRejectionReason("Blurry");
        rejectedPg = pgRepository.save(rejectedPg);
        String rejDelMsg = pgService.deleteImage(rejectedPg.getId(), "studentpg/rj3",
                String.valueOf(rejectedPg.getVersion()));
        assertThat(rejDelMsg).isEqualTo("Image deleted successfully.");
        assertThat(pgRepository.findById(rejectedPg.getId()).orElseThrow().getApprovalStatus())
                .isEqualTo(ApprovalStatus.REJECTED);
        assertThat(mongoTemplate.count(Query.query(Criteria.where("isFeatured").is(true)), PG.class)).isZero();
    }

    @Test
    void omittedLocationPreservesStoredGeoJsonWhileExplicitNullRemovesAndCoordinatesValidateStrictly() {
        Owner owner = saveOwner("loc.owner@example.com", VerificationStatus.VERIFIED, true);
        PG stored = basePg(owner.getId(), "Geo PG", "MP Nagar",
                List.of(img("gl1"), img("gl2"), img("gl3")));
        org.springframework.data.mongodb.core.geo.GeoJsonPoint bhopalPoint =
                new org.springframework.data.mongodb.core.geo.GeoJsonPoint(77.4343, 23.2332);
        stored.setLocation(bhopalPoint);
        PG saved = pgRepository.save(stored);

        // 1. Owner no-op edit with OMITTED location fields preserves stored GeoJSON & keeps APPROVED.
        authAs(owner.getEmail(), "OWNER");
        PG omittedUpdate = basePg(owner.getId(), "Geo PG", "MP Nagar",
                List.of(img("gl1"), img("gl2"), img("gl3")));
        omittedUpdate.setVersion(saved.getVersion());
        String msg = pgService.updatePG(saved.getId(), omittedUpdate, String.valueOf(saved.getVersion()));
        assertThat(msg).isEqualTo("No changes detected. PG status remains unchanged.");
        PG afterOmitted = pgRepository.findById(saved.getId()).orElseThrow();
        assertThat(afterOmitted.getApprovalStatus()).isEqualTo(ApprovalStatus.APPROVED);
        assertThat(afterOmitted.getLocation()).isEqualTo(bhopalPoint);

        // 2. Admin edit with OMITTED location fields also preserves stored GeoJSON.
        authAs("admin@studentpg.in", "ADMIN");
        PG adminOmitted = basePg(owner.getId(), "Geo PG Admin Name", "MP Nagar",
                List.of(img("gl1"), img("gl2"), img("gl3")));
        adminOmitted.setVersion(afterOmitted.getVersion());
        PG afterAdmin = adminServiceA.updatePG(saved.getId(), adminOmitted, String.valueOf(afterOmitted.getVersion()));
        assertThat(afterAdmin.getLocation()).isEqualTo(bhopalPoint);

        // 3. Contradictory derived GeoJSON vs coordinates rejected (400).
        authAs(owner.getEmail(), "OWNER");
        PG contradictory = basePg(owner.getId(), "Geo PG Admin Name", "MP Nagar",
                List.of(img("gl1"), img("gl2"), img("gl3")));
        contradictory.setLatitude(23.2332);
        contradictory.setLongitude(77.4343);
        contradictory.setLocation(new org.springframework.data.mongodb.core.geo.GeoJsonPoint(10.0, 20.0));
        contradictory.setVersion(afterAdmin.getVersion());
        assertThatThrownBy(() -> pgService.updatePG(saved.getId(), contradictory, String.valueOf(afterAdmin.getVersion())))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("must match");

        // 4. Incomplete coordinate (latitude only) rejected (400).
        PG incomplete = basePg(owner.getId(), "Geo PG Admin Name", "MP Nagar",
                List.of(img("gl1"), img("gl2"), img("gl3")));
        incomplete.setLatitude(23.25);
        incomplete.setVersion(afterAdmin.getVersion());
        assertThatThrownBy(() -> pgService.updatePG(saved.getId(), incomplete, String.valueOf(afterAdmin.getVersion())))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Both latitude and longitude");

        // 5. Valid unchanged coordinates keep APPROVED and preserve exact GeoJSON.
        PG sameCoords = basePg(owner.getId(), "Geo PG Admin Name", "MP Nagar",
                List.of(img("gl1"), img("gl2"), img("gl3")));
        sameCoords.setLatitude(23.2332);
        sameCoords.setLongitude(77.4343);
        sameCoords.setVersion(afterAdmin.getVersion());
        assertThat(pgService.updatePG(saved.getId(), sameCoords, String.valueOf(afterAdmin.getVersion())))
                .isEqualTo("No changes detected. PG status remains unchanged.");
        PG afterSameCoords = pgRepository.findById(saved.getId()).orElseThrow();
        assertThat(afterSameCoords.getApprovalStatus())
                .isEqualTo(ApprovalStatus.APPROVED);

        // 6. Explicit null location removes location and triggers moderation (PENDING).
        PG explicitRemove = basePg(owner.getId(), "Geo PG Admin Name", "MP Nagar",
                List.of(img("gl1"), img("gl2"), img("gl3")));
        explicitRemove.setLocation(null);
        explicitRemove.setVersion(afterSameCoords.getVersion());
        String removeMsg = pgService.updatePG(saved.getId(), explicitRemove, String.valueOf(afterSameCoords.getVersion()));
        assertThat(removeMsg).isEqualTo("PG updated successfully. Waiting for admin approval.");
        PG afterRemove = pgRepository.findById(saved.getId()).orElseThrow();
        assertThat(afterRemove.getLocation()).isNull();
        assertThat(afterRemove.getApprovalStatus()).isEqualTo(ApprovalStatus.PENDING);
    }
}
