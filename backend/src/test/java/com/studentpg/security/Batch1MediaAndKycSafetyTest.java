package com.studentpg.security;

import com.cloudinary.Cloudinary;
import com.cloudinary.Uploader;
import com.studentpg.common.exception.ConflictException;
import com.studentpg.infrastructure.cloudinary.CloudinaryService;
import com.studentpg.infrastructure.email.EmailConfig;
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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.RestTemplate;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class Batch1MediaAndKycSafetyTest {

    private static final String CLOUD_NAME = "demo";
    private static final byte[] VALID_PDF = new byte[]{'%', 'P', 'D', 'F', '-', '1', '.', '4', 0x0A};

    @Mock private PGRepository pgRepository;
    @Mock private OwnerRepository ownerRepository;
    @Mock private AdminRepository adminRepository;
    @Mock private UnassignedImageUploadRepository unassignedRepo;
    @Mock private CloudinaryService cloudinaryService;
    @Mock private MongoTemplate mongoTemplate;
    @Mock private JwtService jwtService;
    @Mock private PasswordEncoder passwordEncoder;
    @Mock private com.studentpg.modules.pg.service.FeaturedPgLockService featuredPgLockService;

    private PGService pgService;
    private OwnerService ownerService;
    private AdminService adminService;

    @BeforeEach
    void setUp() {
        lenient().when(featuredPgLockService.executeInFeaturedTransaction(any()))
                .thenAnswer(inv -> {
                    java.util.function.Function<MongoTemplate, Object> fn = inv.getArgument(0);
                    return fn.apply(mongoTemplate);
                });
        pgService = new PGService(pgRepository, ownerRepository, cloudinaryService, unassignedRepo, mongoTemplate, featuredPgLockService);
        ownerService = new OwnerService(ownerRepository, adminRepository, jwtService, cloudinaryService,
                mock(com.studentpg.infrastructure.email.EmailService.class), passwordEncoder, mongoTemplate);
        adminService = new AdminService(pgRepository, ownerRepository, cloudinaryService, mongoTemplate, unassignedRepo, featuredPgLockService);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private Owner authenticate(String id, String email) {
        Owner owner = new Owner();
        owner.setId(id);
        owner.setEmail(email);
        owner.setActive(true);
        owner.setVerificationStatus(VerificationStatus.REJECTED);
        TestingAuthenticationToken auth = new TestingAuthenticationToken(email, "pw", "ROLE_OWNER");
        auth.setAuthenticated(true);
        SecurityContextHolder.getContext().setAuthentication(auth);
        when(ownerRepository.findByEmailIgnoreCase(email)).thenReturn(Optional.of(owner));
        return owner;
    }

    private void authenticateAdmin(String email) {
        TestingAuthenticationToken auth = new TestingAuthenticationToken(email, "pw", "ROLE_ADMIN");
        auth.setAuthenticated(true);
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    private UnassignedImageUpload ownedRecord(String suffix, String ownerId) {
        PGImage img = validImg(suffix);
        return new UnassignedImageUpload(img.getPublicId(), ownerId, Instant.now(), img.getUrl(), "jpg", "image");
    }

    private CloudinaryService.UploadedPgImage uploadedMeta(String suffix) {
        PGImage img = validImg(suffix);
        return new CloudinaryService.UploadedPgImage(img.getPublicId(), img.getUrl(), "jpg", "image");
    }

    private PGImage validImg(String suffix) {
        String pid = "studentpg/" + suffix;
        return new PGImage(pid, "https://res.cloudinary.com/" + CLOUD_NAME + "/image/upload/v1735000000/" + pid + ".jpg");
    }

    private PG basePg(List<PGImage> images) {
        PG pg = new PG();
        pg.setPgName("MP Nagar Residency");
        pg.setCity("Bhopal");
        pg.setState("MP");
        pg.setAddress("Zone 1");
        pg.setLandmark("MP Nagar");
        pg.setPincode("462011");
        pg.setRent(new BigDecimal("7000"));
        pg.setImages(images);
        return pg;
    }

    private OwnerVerificationRequest aadhaarRequest() {
        OwnerVerificationRequest req = new OwnerVerificationRequest();
        req.setLegalName("Ankit Sharma");
        req.setDocumentType("AADHAAR");
        req.setDocumentNumber("123456789012");
        return req;
    }

    private byte[] validPng() throws IOException {
        BufferedImage img = new BufferedImage(10, 10, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return out.toByteArray();
    }

    @Test
    void deleteUnassignedImageFailsClosedWhenRecordMissingOrRepoErrors() {
        authenticate("owner-a", "a@example.com");
        when(pgRepository.existsByImagesPublicId("studentpg/unknown")).thenReturn(false);
        when(unassignedRepo.findByPublicId("studentpg/unknown")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> pgService.deleteUnassignedImage("studentpg/unknown"))
                .isInstanceOf(AccessDeniedException.class);
        verifyNoInteractions(cloudinaryService);

        when(unassignedRepo.findByPublicId("studentpg/unknown"))
                .thenThrow(new DataAccessResourceFailureException("db down"));
        assertThatThrownBy(() -> pgService.deleteUnassignedImage("studentpg/unknown"))
                .isInstanceOf(AccessDeniedException.class);
        verifyNoInteractions(cloudinaryService);

        when(pgRepository.existsByImagesPublicId("studentpg/unknown"))
                .thenThrow(new DataAccessResourceFailureException("pg check failed"));
        assertThatThrownBy(() -> pgService.deleteUnassignedImage("studentpg/unknown"))
                .isInstanceOf(AccessDeniedException.class);
        verifyNoInteractions(cloudinaryService);
    }

    @Test
    void deleteUnassignedImageSkipsRestoreWhenPgCheckFailsOrReportsReferenced() throws Exception {
        authenticate("owner-a", "a@example.com");
        UnassignedImageUpload record = new UnassignedImageUpload("studentpg/img-1", "owner-a", Instant.now());
        when(pgRepository.existsByImagesPublicId("studentpg/img-1"))
                .thenReturn(false)
                .thenReturn(true);
        when(unassignedRepo.findByPublicId("studentpg/img-1")).thenReturn(Optional.of(record));
        when(unassignedRepo.deleteByPublicIdAndOwnerId("studentpg/img-1", "owner-a")).thenReturn(1L);
        doThrow(new IOException("timeout after delete")).when(cloudinaryService).deleteImage("studentpg/img-1");

        assertThatThrownBy(() -> pgService.deleteUnassignedImage("studentpg/img-1"))
                .isInstanceOf(IOException.class);
        verify(unassignedRepo, never()).save(any());

        when(pgRepository.existsByImagesPublicId("studentpg/img-1"))
                .thenReturn(false)
                .thenThrow(new DataAccessResourceFailureException("db unavailable"));
        assertThatThrownBy(() -> pgService.deleteUnassignedImage("studentpg/img-1"))
                .isInstanceOf(IOException.class);
        verify(unassignedRepo, never()).save(any());
    }

    @Test
    void deleteUnassignedImageBlocksCrossOwnerAndIssueReportAssets() {
        authenticate("owner-b", "b@example.com");
        when(pgRepository.existsByImagesPublicId("studentpg/alice-1")).thenReturn(false);
        when(unassignedRepo.findByPublicId("studentpg/alice-1"))
                .thenReturn(Optional.of(new UnassignedImageUpload("studentpg/alice-1", "owner-a", Instant.now())));

        assertThatThrownBy(() -> pgService.deleteUnassignedImage("studentpg/alice-1"))
                .isInstanceOf(AccessDeniedException.class);

        assertThatThrownBy(() -> pgService.deleteUnassignedImage("studentpg/issue-reports/evidence-1"))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(cloudinaryService);
    }

    @Test
    void isSafePgAssetPublicIdUsesAllowlistAndRejectsMixedCaseAndMalformedIds() {
        assertThat(PGService.isSafePgAssetPublicId("studentpg/abc_123-XYZ")).isTrue();
        assertThat(PGService.isSafePgAssetPublicId("studentpg/owners/1")).isFalse();
        assertThat(PGService.isSafePgAssetPublicId("studentpg/OWNERS/1")).isFalse();
        assertThat(PGService.isSafePgAssetPublicId("studentpg/owners")).isFalse();
        assertThat(PGService.isSafePgAssetPublicId("studentpg/OWNERS")).isFalse();
        assertThat(PGService.isSafePgAssetPublicId("studentpg/owner-verifications/1")).isFalse();
        assertThat(PGService.isSafePgAssetPublicId("studentpg/Owner-Verifications/1")).isFalse();
        assertThat(PGService.isSafePgAssetPublicId("studentpg/issue-reports/1")).isFalse();
        assertThat(PGService.isSafePgAssetPublicId("studentpg/Issue-Reports/1")).isFalse();
        assertThat(PGService.isSafePgAssetPublicId("studentpg/nested/sub")).isFalse();
        assertThat(PGService.isSafePgAssetPublicId("studentpg/a..b")).isFalse();
        assertThat(PGService.isSafePgAssetPublicId("studentpg/a%2fb")).isFalse();
        assertThat(PGService.isSafePgAssetPublicId("studentpg/a.jpg")).isFalse();
        assertThat(PGService.isSafePgAssetPublicId("studentpg/a b")).isFalse();
        assertThat(PGService.isSafePgAssetPublicId("studentpg/")).isFalse();
        assertThat(PGService.isSafePgAssetPublicId("other/1")).isFalse();
        assertThat(PGService.isSafePgAssetPublicId(null)).isFalse();
        assertThat(PGService.isSafePgAssetPublicId("")).isFalse();
        assertThat(PGService.isSafePgAssetPublicId("studentpg/" + "a".repeat(181))).isFalse();
    }

    @Test
    void addPGRejectsCrossOwnerDuplicateSpoofedUrlAndIssueReportAssets() {
        authenticate("owner-a", "a@example.com");
        when(cloudinaryService.getCloudName()).thenReturn(CLOUD_NAME);

        PG dupPg = basePg(List.of(validImg("1"), validImg("1"), validImg("2")));
        assertThatThrownBy(() -> pgService.addPG(dupPg))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Duplicate");

        PG spoofUrl = basePg(List.of(
                new PGImage("studentpg/1", "https://evil.example/fake.jpg"),
                validImg("2"),
                validImg("3")
        ));
        assertThatThrownBy(() -> pgService.addPG(spoofUrl))
                .isInstanceOf(IllegalArgumentException.class);

        PG mismatchUrl = basePg(List.of(
                new PGImage("studentpg/1", "https://res.cloudinary.com/demo/image/upload/v1/studentpg/other.jpg"),
                validImg("2"),
                validImg("3")
        ));
        assertThatThrownBy(() -> pgService.addPG(mismatchUrl))
                .isInstanceOf(IllegalArgumentException.class);

        PG issueAsset = basePg(List.of(
                new PGImage("studentpg/Issue-Reports/1", "https://res.cloudinary.com/demo/image/upload/v1/studentpg/Issue-Reports/1.jpg"),
                validImg("2"),
                validImg("3")
        ));
        assertThatThrownBy(() -> pgService.addPG(issueAsset))
                .isInstanceOf(IllegalArgumentException.class);

        when(unassignedRepo.findByPublicId("studentpg/b-owned"))
                .thenReturn(Optional.of(new UnassignedImageUpload("studentpg/b-owned", "owner-b", Instant.now())));
        PG crossOwner = basePg(List.of(validImg("b-owned"), validImg("2"), validImg("3")));
        assertThatThrownBy(() -> pgService.addPG(crossOwner))
                .isInstanceOf(AccessDeniedException.class);
        verify(pgRepository, never()).save(any());
    }

    @Test
    void concurrentClaimsAllowOnlyOneListingToAttachSameUploadUnitMock() throws Exception {
        Owner owner = new Owner();
        owner.setId("owner-a");
        owner.setEmail("a@example.com");
        owner.setActive(true);
        when(ownerRepository.findByEmailIgnoreCase("a@example.com")).thenReturn(Optional.of(owner));
        when(cloudinaryService.getCloudName()).thenReturn(CLOUD_NAME);

        UnassignedImageUpload shared = ownedRecord("shared", "owner-a");
        when(unassignedRepo.findByPublicId("studentpg/shared")).thenReturn(Optional.of(shared));
        lenient().when(unassignedRepo.findByPublicId("studentpg/u2")).thenReturn(Optional.of(ownedRecord("u2", "owner-a")));
        lenient().when(unassignedRepo.findByPublicId("studentpg/u3")).thenReturn(Optional.of(ownedRecord("u3", "owner-a")));
        lenient().when(unassignedRepo.findByPublicId("studentpg/u4")).thenReturn(Optional.of(ownedRecord("u4", "owner-a")));
        lenient().when(unassignedRepo.findByPublicId("studentpg/u5")).thenReturn(Optional.of(ownedRecord("u5", "owner-a")));

        AtomicBoolean sharedClaimed = new AtomicBoolean(false);
        when(unassignedRepo.deleteByPublicIdAndOwnerId("studentpg/shared", "owner-a"))
                .thenAnswer(inv -> sharedClaimed.compareAndSet(false, true) ? 1L : 0L);
        lenient().when(unassignedRepo.deleteByPublicIdAndOwnerId("studentpg/u2", "owner-a")).thenReturn(1L);
        lenient().when(unassignedRepo.deleteByPublicIdAndOwnerId("studentpg/u3", "owner-a")).thenReturn(1L);
        lenient().when(unassignedRepo.deleteByPublicIdAndOwnerId("studentpg/u4", "owner-a")).thenReturn(1L);
        lenient().when(unassignedRepo.deleteByPublicIdAndOwnerId("studentpg/u5", "owner-a")).thenReturn(1L);
        when(pgRepository.save(any(PG.class))).thenAnswer(inv -> inv.getArgument(0));

        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger successes = new AtomicInteger();
        AtomicInteger denied = new AtomicInteger();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> f1 = pool.submit(() -> {
                TestingAuthenticationToken auth = new TestingAuthenticationToken("a@example.com", "pw", "ROLE_OWNER");
                auth.setAuthenticated(true);
                SecurityContextHolder.getContext().setAuthentication(auth);
                try {
                    start.await();
                    pgService.addPG(basePg(List.of(validImg("shared"), validImg("u2"), validImg("u3"))));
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
                TestingAuthenticationToken auth = new TestingAuthenticationToken("a@example.com", "pw", "ROLE_OWNER");
                auth.setAuthenticated(true);
                SecurityContextHolder.getContext().setAuthentication(auth);
                try {
                    start.await();
                    pgService.addPG(basePg(List.of(validImg("shared"), validImg("u4"), validImg("u5"))));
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
        verify(pgRepository, times(1)).save(any(PG.class));
    }

    @Test
    void addPGPreservesClaimsOnAmbiguousSaveFailureAndRestoresOnDefinitePreSaveError() {
        authenticate("owner-a", "a@example.com");
        when(cloudinaryService.getCloudName()).thenReturn(CLOUD_NAME);
        PGImage img1 = validImg("1");
        PGImage img2 = validImg("2");
        PGImage img3 = validImg("3");

        UnassignedImageUpload r1 = ownedRecord("1", "owner-a");
        UnassignedImageUpload r2 = ownedRecord("2", "owner-a");
        UnassignedImageUpload r3 = ownedRecord("3", "owner-a");
        when(unassignedRepo.findByPublicId(img1.getPublicId())).thenReturn(Optional.of(r1));
        when(unassignedRepo.findByPublicId(img2.getPublicId())).thenReturn(Optional.of(r2));
        when(unassignedRepo.findByPublicId(img3.getPublicId())).thenReturn(Optional.of(r3));
        when(unassignedRepo.deleteByPublicIdAndOwnerId(anyString(), eq("owner-a"))).thenReturn(1L);
        when(pgRepository.save(any(PG.class))).thenThrow(new DataAccessResourceFailureException("timeout after commit"));

        assertThatThrownBy(() -> pgService.addPG(basePg(List.of(img1, img2, img3))))
                .isInstanceOf(DataAccessResourceFailureException.class);
        verify(unassignedRepo, never()).save(any());

        PG preSaveFail = basePg(List.of(img1, img2, img3));
        preSaveFail.setAadhaarNumber("bad");
        assertThatThrownBy(() -> pgService.addPG(preSaveFail))
                .isInstanceOf(IllegalArgumentException.class);
        verify(unassignedRepo).save(r1);
        verify(unassignedRepo).save(r2);
        verify(unassignedRepo).save(r3);
    }

    @Test
    void uploadSingleImagePreservesCloudinaryAssetOnAmbiguousSaveAndCleansUpOnDefiniteError() throws Exception {
        authenticate("owner-a", "a@example.com");
        CloudinaryService.UploadedPgImage uploaded = uploadedMeta("u-ambig");
        when(cloudinaryService.getCloudName()).thenReturn(CLOUD_NAME);
        when(cloudinaryService.uploadImageWithMetadata(any())).thenReturn(uploaded);

        when(unassignedRepo.save(any()))
                .thenThrow(new DataAccessResourceFailureException("write timeout"))
                .thenThrow(new DuplicateKeyException("already exists"))
                .thenThrow(new IllegalArgumentException("invalid entity"));
        assertThatThrownBy(() -> pgService.uploadSingleImage(new MockMultipartFile("image", "p.png", "image/png", validPng())))
                .isInstanceOf(DataAccessResourceFailureException.class);
        verify(cloudinaryService, never()).deleteImage(anyString());

        assertThatThrownBy(() -> pgService.uploadSingleImage(new MockMultipartFile("image", "p.png", "image/png", validPng())))
                .isInstanceOf(DuplicateKeyException.class);
        verify(cloudinaryService, never()).deleteImage(anyString());

        when(pgRepository.existsByImagesPublicId(uploaded.publicId())).thenReturn(false);
        when(unassignedRepo.findByPublicId(uploaded.publicId())).thenReturn(Optional.empty());
        assertThatThrownBy(() -> pgService.uploadSingleImage(new MockMultipartFile("image", "p.png", "image/png", validPng())))
                .isInstanceOf(IllegalArgumentException.class);
        verify(cloudinaryService).deleteImage(uploaded.publicId());
    }

    @Test
    void uploadImagesAndReplaceImagePreserveAssetsOnAmbiguousPgSave() throws Exception {
        authenticate("owner-a", "a@example.com");
        PG existing = basePg(List.of(validImg("e1"), validImg("e2"), validImg("e3")));
        existing.setId("pg-1");
        existing.setOwnerId("owner-a");
        when(pgRepository.findById("pg-1")).thenReturn(Optional.of(existing));
        when(mongoTemplate.findById("pg-1", PG.class)).thenReturn(existing);
        when(cloudinaryService.getCloudName()).thenReturn(CLOUD_NAME);
        when(cloudinaryService.uploadImageWithMetadata(any())).thenReturn(uploadedMeta("new-1"));
        when(mongoTemplate.save(any(PG.class))).thenThrow(new DataAccessResourceFailureException("socket timeout"));

        MockMultipartFile file = new MockMultipartFile("images", "room.png", "image/png", validPng());
        assertThatThrownBy(() -> pgService.uploadImages("pg-1", new org.springframework.web.multipart.MultipartFile[]{file}, "legacy"))
                .isInstanceOf(DataAccessResourceFailureException.class);
        verify(cloudinaryService, never()).deleteImage(anyString());

        assertThatThrownBy(() -> pgService.replaceImage("pg-1", "studentpg/e1", file, "legacy"))
                .isInstanceOf(DataAccessResourceFailureException.class);
        verify(cloudinaryService, never()).deleteImage(anyString());
    }

    @Test
    void uploadImagesSkipsCleanupWhenUnassignedRepoMissingOrAssetReferenced() throws Exception {
        PGService withoutRepo = new PGService(pgRepository, ownerRepository, cloudinaryService, null, mongoTemplate, featuredPgLockService);
        authenticate("owner-a", "a@example.com");
        PG existing = basePg(List.of(validImg("e1")));
        existing.setId("pg-2");
        existing.setOwnerId("owner-a");
        when(pgRepository.findById("pg-2")).thenReturn(Optional.of(existing));
        when(cloudinaryService.getCloudName()).thenReturn(CLOUD_NAME);
        when(cloudinaryService.uploadImageWithMetadata(any()))
                .thenReturn(uploadedMeta("first-ok"))
                .thenThrow(new IOException("second failed"));

        MockMultipartFile file = new MockMultipartFile("images", "room.png", "image/png", validPng());
        assertThatThrownBy(() -> withoutRepo.uploadImages("pg-2", new org.springframework.web.multipart.MultipartFile[]{file, file}, "legacy"))
                .isInstanceOf(IOException.class);
        verify(cloudinaryService, never()).deleteImage(anyString());
    }

    @Test
    void updatePGPreservesUnchangedLegacyImagesAndRejectsModifiedLegacyUrl() {
        authenticate("owner-a", "a@example.com");
        PGImage legacy1 = new PGImage("legacy_1", "/areas/mp-nagar.jpg");
        PGImage legacy2 = new PGImage("legacy_2", "/areas/arera-colony.jpg");
        PGImage legacy3 = new PGImage("legacy_3", "/areas/kolar-road.jpg");
        PG existing = basePg(List.of(legacy1, legacy2, legacy3));
        existing.setId("pg-1");
        existing.setOwnerId("owner-a");
        existing.setApprovalStatus(ApprovalStatus.APPROVED);
        when(pgRepository.findById("pg-1")).thenReturn(Optional.of(existing));
        when(mongoTemplate.findById("pg-1", PG.class)).thenReturn(existing);
        when(mongoTemplate.save(any(PG.class))).thenAnswer(inv -> inv.getArgument(0));

        PG unchangedUpdate = basePg(List.of(
                new PGImage("legacy_1", "/areas/mp-nagar.jpg"),
                new PGImage("legacy_2", "/areas/arera-colony.jpg"),
                new PGImage("legacy_3", "/areas/kolar-road.jpg")
        ));
        pgService.updatePG("pg-1", unchangedUpdate, "legacy");
        verify(mongoTemplate).save(existing);

        PG tamperedUrl = basePg(List.of(
                new PGImage("legacy_1", "https://evil.example/hijack.jpg"),
                new PGImage("legacy_2", "/areas/arera-colony.jpg"),
                new PGImage("legacy_3", "/areas/kolar-road.jpg")
        ));
        assertThatThrownBy(() -> pgService.updatePG("pg-1", tamperedUrl, "legacy"))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void adminCreatePGRefusesNewOwnerUploadAndUnownedImagesWhilePreservingExistingOnEdit() {
        when(cloudinaryService.getCloudName()).thenReturn(CLOUD_NAME);
        PG issuePg = basePg(List.of(new PGImage("studentpg/Issue-Reports/1",
                "https://res.cloudinary.com/demo/image/upload/v1/studentpg/Issue-Reports/1.jpg")));
        assertThatThrownBy(() -> adminService.createPG(issuePg))
                .isInstanceOf(IllegalArgumentException.class);

        PG dupPg = basePg(List.of(validImg("a"), validImg("a")));
        assertThatThrownBy(() -> adminService.createPG(dupPg))
                .isInstanceOf(IllegalArgumentException.class);

        when(unassignedRepo.findByPublicId("studentpg/owner-draft"))
                .thenReturn(Optional.of(new UnassignedImageUpload("studentpg/owner-draft", "owner-a", Instant.now())));
        PG stealDraft = basePg(List.of(validImg("owner-draft")));
        assertThatThrownBy(() -> adminService.createPG(stealDraft))
                .isInstanceOf(AccessDeniedException.class);

        when(unassignedRepo.findByPublicId("studentpg/arbitrary-new")).thenReturn(Optional.empty());
        when(pgRepository.existsByImagesPublicId("studentpg/arbitrary-new")).thenReturn(false);
        PG unownedNew = basePg(List.of(validImg("arbitrary-new")));
        assertThatThrownBy(() -> adminService.createPG(unownedNew))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("authorized owner upload");

        // Admin edit preserving existing images still succeeds
        PG existing = basePg(List.of(new PGImage("legacy_1", "/areas/mp-nagar.jpg")));
        existing.setId("pg-edit");
        existing.setVersion(2L);
        when(mongoTemplate.findById("pg-edit", PG.class)).thenReturn(existing);
        when(mongoTemplate.save(existing)).thenReturn(existing);
        PG editReq = basePg(List.of(new PGImage("legacy_1", "/areas/mp-nagar.jpg")));
        editReq.setVersion(2L);
        assertThat(adminService.updatePG("pg-edit", editReq).getId()).isEqualTo("pg-edit");

        // Stale client version rejected with 409 ConflictException
        PG staleAdminEdit = basePg(List.of(new PGImage("legacy_1", "/areas/mp-nagar.jpg")));
        staleAdminEdit.setVersion(1L);
        assertThatThrownBy(() -> adminService.updatePG("pg-edit", staleAdminEdit))
                .isInstanceOf(ConflictException.class);

        // Missing client version on versioned PG rejected with 409 ConflictException
        PG missingVerAdminEdit = basePg(List.of(new PGImage("legacy_1", "/areas/mp-nagar.jpg")));
        missingVerAdminEdit.setVersion(null);
        assertThatThrownBy(() -> adminService.updatePG("pg-edit", missingVerAdminEdit))
                .isInstanceOf(ConflictException.class);

        // Legacy PG with null version rejects omitted version and requires explicit "legacy" token
        PG legacyNullVer = basePg(List.of(new PGImage("legacy_1", "/areas/mp-nagar.jpg")));
        legacyNullVer.setId("pg-legacy-null");
        legacyNullVer.setVersion(null);
        when(mongoTemplate.findById("pg-legacy-null", PG.class)).thenReturn(legacyNullVer);
        when(mongoTemplate.save(legacyNullVer)).thenReturn(legacyNullVer);
        assertThatThrownBy(() -> adminService.updatePG("pg-legacy-null", missingVerAdminEdit))
                .isInstanceOf(ConflictException.class);
        assertThat(adminService.updatePG("pg-legacy-null", missingVerAdminEdit, "legacy").getId()).isEqualTo("pg-legacy-null");
    }

    @Test
    void ownerUpdatePGRejectsMissingOrStaleVersionBeforeClaimingUploads() {
        authenticate("owner-a", "a@example.com");
        PG existing = basePg(List.of(validImg("1"), validImg("2"), validImg("3")));
        existing.setId("pg-ver");
        existing.setOwnerId("owner-a");
        existing.setVersion(3L);
        when(pgRepository.findById("pg-ver")).thenReturn(Optional.of(existing));

        PG missingVer = basePg(List.of(validImg("1"), validImg("2"), validImg("4")));
        missingVer.setVersion(null);
        assertThatThrownBy(() -> pgService.updatePG("pg-ver", missingVer))
                .isInstanceOf(ConflictException.class);

        PG staleVer = basePg(List.of(validImg("1"), validImg("2"), validImg("4")));
        staleVer.setVersion(2L);
        assertThatThrownBy(() -> pgService.updatePG("pg-ver", staleVer))
                .isInstanceOf(ConflictException.class);

        verifyNoInteractions(unassignedRepo);
        verify(pgRepository, never()).save(any());
    }

    @Test
    void deletePGPreservesCloudinaryAssetsOnConflictFailureOrActiveUploadRef() throws Exception {
        authenticate("owner-a", "a@example.com");
        PG existing = basePg(List.of(validImg("d1"), validImg("d2")));
        existing.setId("pg-del-1");
        existing.setOwnerId("owner-a");
        existing.setVersion(1L);
        when(pgRepository.findById("pg-del-1")).thenReturn(Optional.of(existing));
        when(mongoTemplate.findById("pg-del-1", PG.class)).thenReturn(existing);
        when(mongoTemplate.findAndRemove(any(Query.class), eq(PG.class)))
                .thenThrow(new org.springframework.dao.OptimisticLockingFailureException("stale"));

        assertThatThrownBy(() -> pgService.deletePG("pg-del-1", "1"))
                .isInstanceOf(org.springframework.dao.OptimisticLockingFailureException.class);
        verifyNoInteractions(cloudinaryService);

        authenticateAdmin("admin@studentpg.in");
        when(mongoTemplate.findAndRemove(any(Query.class), eq(PG.class)))
                .thenThrow(new DataAccessResourceFailureException("db down"));
        assertThatThrownBy(() -> adminService.deletePG("pg-del-1", "1"))
                .isInstanceOf(DataAccessResourceFailureException.class);
        verifyNoInteractions(cloudinaryService);

        doReturn(existing).when(mongoTemplate).findAndRemove(any(Query.class), eq(PG.class));
        when(pgRepository.existsByImagesPublicId("studentpg/d1")).thenReturn(false);
        when(pgRepository.existsByImagesPublicId("studentpg/d2")).thenReturn(false);
        when(unassignedRepo.findByPublicId("studentpg/d1"))
                .thenReturn(Optional.of(new UnassignedImageUpload("studentpg/d1", "owner-a", Instant.now())));
        when(unassignedRepo.findByPublicId("studentpg/d2")).thenReturn(Optional.empty());

        adminService.deletePG("pg-del-1", "1");
        verify(cloudinaryService, never()).deleteImage("studentpg/d1");
        verify(cloudinaryService).deleteImage("studentpg/d2");
    }

    @Test
    void adminKycReviewUsesAtomicConditionalUpdateAndRejectsStaleOrMalformedDocumentRef() {
        authenticateAdmin("admin@studentpg.in");
        Owner pendingOwner = new Owner();
        pendingOwner.setId("owner-1");
        pendingOwner.setVerificationStatus(VerificationStatus.PENDING);
        pendingOwner.setVerificationDocumentPublicId("studentpg/owner-verifications/doc-a");
        Instant subAt = Instant.parse("2026-12-29T05:00:00Z");
        pendingOwner.setVerificationSubmittedAt(subAt);
        String refA = com.studentpg.common.util.VerificationDocumentRef.compute("owner-1", "studentpg/owner-verifications/doc-a", subAt);
        String wrongRef = "f".repeat(64);

        assertThatThrownBy(() -> adminService.approveOwnerVerification("owner-1", "bad-ref"))
                .isInstanceOf(IllegalArgumentException.class);

        when(ownerRepository.findById("owner-1")).thenReturn(Optional.of(pendingOwner));
        assertThatThrownBy(() -> adminService.approveOwnerVerification("owner-1", wrongRef))
                .isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> adminService.getVerificationDocument("owner-1", wrongRef))
                .isInstanceOf(ConflictException.class);
        verify(mongoTemplate, never()).findAndModify(any(Query.class), any(Update.class), any(FindAndModifyOptions.class), eq(Owner.class));

        when(mongoTemplate.findAndModify(any(Query.class), any(Update.class), any(FindAndModifyOptions.class), eq(Owner.class)))
                .thenReturn(null);
        assertThatThrownBy(() -> adminService.approveOwnerVerification("owner-1", refA))
                .isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> adminService.rejectOwnerVerification("owner-1", "Mismatch", refA))
                .isInstanceOf(ConflictException.class);
        verify(ownerRepository, never()).save(any());

        when(ownerRepository.findById("missing")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> adminService.approveOwnerVerification("missing", refA))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Owner not found.");
    }

    @Test
    void missingMongoTemplateFailsClosedForKycSubmitAndAdminReview() {
        OwnerService noMongoOwnerService = new OwnerService(ownerRepository, adminRepository, jwtService,
                cloudinaryService, mock(com.studentpg.infrastructure.email.EmailService.class), passwordEncoder, null);
        authenticate("owner-nm", "nm@example.com");
        MockMultipartFile pdf = new MockMultipartFile("document", "aadhaar.pdf", "application/pdf", VALID_PDF);

        assertThatThrownBy(() -> noMongoOwnerService.submitVerification(aadhaarRequest(), pdf))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Verification persistence is unavailable.");
        verifyNoInteractions(cloudinaryService);
        verify(ownerRepository, never()).save(any());

        AdminService noMongoAdminService = new AdminService(pgRepository, ownerRepository, cloudinaryService, null);
        String ref = "a".repeat(64);
        assertThatThrownBy(() -> noMongoAdminService.approveOwnerVerification("owner-1", ref))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Owner verification persistence is unavailable.");
        assertThatThrownBy(() -> noMongoAdminService.rejectOwnerVerification("owner-1", "Blurred", ref))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Owner verification persistence is unavailable.");
        verify(ownerRepository, never()).save(any());
    }

    @Test
    void kycReplacementFailurePreservesOldDocumentAndNeverDeletesBeforeUpload() throws Exception {
        Owner owner = authenticate("owner-k1", "k1@example.com");
        owner.setVerificationDocumentPublicId("studentpg/owner-verifications/old-doc");
        owner.setVerificationDocumentResourceType("raw");
        when(cloudinaryService.uploadVerificationDocument(any())).thenThrow(new IOException("cloudinary down"));

        MockMultipartFile pdf = new MockMultipartFile("document", "aadhaar.pdf", "application/pdf", VALID_PDF);
        assertThatThrownBy(() -> ownerService.submitVerification(aadhaarRequest(), pdf))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Document upload failed");

        verify(cloudinaryService, never()).deleteVerificationDocument(anyString());
        verify(cloudinaryService, never()).deleteVerificationDocument(anyString(), anyString());
        verify(mongoTemplate, never()).findAndModify(any(Query.class), any(Update.class), any(FindAndModifyOptions.class), eq(Owner.class));
        assertThat(owner.getVerificationDocumentPublicId()).isEqualTo("studentpg/owner-verifications/old-doc");
    }

    @Test
    void kycAmbiguousDbWritePreservesNewAndOldDocuments() throws Exception {
        Owner owner = authenticate("owner-k2", "k2@example.com");
        owner.setVerificationDocumentPublicId("studentpg/owner-verifications/old-doc");
        owner.setVerificationDocumentResourceType("raw");
        when(cloudinaryService.uploadVerificationDocument(any())).thenReturn(Map.of(
                "publicId", "studentpg/owner-verifications/new-doc",
                "format", "pdf",
                "resourceType", "raw"
        ));
        when(mongoTemplate.findAndModify(any(Query.class), any(Update.class), any(FindAndModifyOptions.class), eq(Owner.class)))
                .thenThrow(new DataAccessResourceFailureException("mongo timeout after commit"));

        MockMultipartFile pdf = new MockMultipartFile("document", "aadhaar.pdf", "application/pdf", VALID_PDF);
        assertThatThrownBy(() -> ownerService.submitVerification(aadhaarRequest(), pdf))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Unable to save verification submission");

        verify(cloudinaryService, never()).deleteVerificationDocument(anyString());
        verify(cloudinaryService, never()).deleteVerificationDocument(anyString(), anyString());
    }

    @Test
    void kycConcurrentReplacementConflictSkipsCleanupIfLookupFailsOrReferencesUpload() throws Exception {
        Owner owner = authenticate("owner-k3", "k3@example.com");
        owner.setVerificationDocumentPublicId("studentpg/owner-verifications/old-doc");
        owner.setVerificationDocumentResourceType("image");
        when(cloudinaryService.uploadVerificationDocument(any())).thenReturn(Map.of(
                "publicId", "studentpg/owner-verifications/loser-doc",
                "format", "pdf",
                "resourceType", "raw"
        ));
        when(mongoTemplate.findAndModify(any(Query.class), any(Update.class), any(FindAndModifyOptions.class), eq(Owner.class)))
                .thenReturn(null);

        Owner winnerState = new Owner();
        winnerState.setId("owner-k3");
        winnerState.setVerificationDocumentPublicId("studentpg/owner-verifications/winner-doc");
        MockMultipartFile pdf = new MockMultipartFile("document", "aadhaar.pdf", "application/pdf", VALID_PDF);
        when(ownerRepository.findById("owner-k3"))
                .thenThrow(new DataAccessResourceFailureException("read failed"))
                .thenReturn(Optional.of(winnerState));
        assertThatThrownBy(() -> ownerService.submitVerification(aadhaarRequest(), pdf))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("already under review");
        verify(cloudinaryService, never()).deleteVerificationDocument(anyString(), anyString());

        when(mongoTemplate.exists(any(Query.class), eq(Owner.class))).thenReturn(false);
        assertThatThrownBy(() -> ownerService.submitVerification(aadhaarRequest(), pdf))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("already under review");
        verify(cloudinaryService).deleteVerificationDocument("studentpg/owner-verifications/loser-doc", "raw");
    }

    @Test
    void kycSuccessfulReplacementSkipsOldDeleteWhenStillReferencedByAnotherOwner() throws Exception {
        Owner owner = authenticate("owner-k4", "k4@example.com");
        owner.setVerificationDocumentPublicId("studentpg/owner-verifications/shared-old");
        owner.setVerificationDocumentResourceType("raw");
        when(cloudinaryService.uploadVerificationDocument(any())).thenReturn(Map.of(
                "publicId", "studentpg/owner-verifications/new-pdf",
                "format", "pdf",
                "resourceType", "raw"
        ));
        when(mongoTemplate.findAndModify(any(Query.class), any(Update.class), any(FindAndModifyOptions.class), eq(Owner.class)))
                .thenReturn(owner);
        when(mongoTemplate.exists(any(Query.class), eq(Owner.class))).thenReturn(true);

        MockMultipartFile pdf = new MockMultipartFile("document", "aadhaar.pdf", "application/pdf", VALID_PDF);
        assertThat(ownerService.submitVerification(aadhaarRequest(), pdf)).contains("Verification submitted successfully");
        verify(cloudinaryService, never()).deleteVerificationDocument(anyString());
        verify(cloudinaryService, never()).deleteVerificationDocument(anyString(), anyString());
    }

    @Test
    void kycSuccessfulReplacementPersistsBeforeDeletingOldDocWithResourceType() throws Exception {
        Owner owner = authenticate("owner-k5", "k5@example.com");
        owner.setVerificationDocumentPublicId("studentpg/owner-verifications/old-pdf");
        owner.setVerificationDocumentResourceType("raw");
        when(cloudinaryService.uploadVerificationDocument(any())).thenReturn(Map.of(
                "publicId", "studentpg/owner-verifications/new-pdf",
                "format", "pdf",
                "resourceType", "raw"
        ));
        when(mongoTemplate.findAndModify(any(Query.class), any(Update.class), any(FindAndModifyOptions.class), eq(Owner.class)))
                .thenReturn(owner);
        when(mongoTemplate.exists(any(Query.class), eq(Owner.class))).thenReturn(false);

        MockMultipartFile pdf = new MockMultipartFile("document", "aadhaar.pdf", "application/pdf", VALID_PDF);
        String msg = ownerService.submitVerification(aadhaarRequest(), pdf);
        assertThat(msg).contains("Verification submitted successfully");

        InOrder order = inOrder(cloudinaryService, mongoTemplate);
        order.verify(cloudinaryService).uploadVerificationDocument(pdf);
        order.verify(mongoTemplate).findAndModify(any(Query.class), any(Update.class), any(FindAndModifyOptions.class), eq(Owner.class));
        order.verify(cloudinaryService).deleteVerificationDocument("studentpg/owner-verifications/old-pdf", "raw");
    }

    @Test
    void kycUploadUsesUniquePublicIdDisablesOverwriteAndValidatesResourceType() throws Exception {
        Cloudinary cloudinary = mock(Cloudinary.class);
        Uploader uploader = mock(Uploader.class);
        doReturn(uploader).when(cloudinary).uploader();
        when(uploader.upload(any(byte[].class), anyMap())).thenAnswer(inv -> {
            @SuppressWarnings("unchecked")
            Map<String, Object> opts = inv.getArgument(1);
            return Map.of(
                    "public_id", opts.get("public_id").toString(),
                    "format", "pdf",
                    "resource_type", "raw"
            );
        });
        CloudinaryService realService = new CloudinaryService(cloudinary);

        Map<String, String> first = realService.uploadVerificationDocumentBytes(VALID_PDF, "a.pdf", "application/pdf");
        Map<String, String> second = realService.uploadVerificationDocumentBytes(VALID_PDF, "b.pdf", "application/pdf");
        assertThat(first.get("publicId")).startsWith("studentpg/owner-verifications/");
        assertThat(second.get("publicId")).startsWith("studentpg/owner-verifications/");
        assertThat(first.get("publicId")).isNotEqualTo(second.get("publicId"));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> optsCaptor = ArgumentCaptor.forClass(Map.class);
        verify(uploader, times(2)).upload(any(byte[].class), optsCaptor.capture());
        assertThat(optsCaptor.getValue())
                .containsEntry("overwrite", false)
                .containsEntry("unique_filename", false)
                .containsEntry("type", "authenticated")
                .doesNotContainKey("folder");

        assertThatThrownBy(() -> realService.uploadVerificationDocumentBytes(VALID_PDF, "x.html", "text/html"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> realService.deleteVerificationDocument("studentpg/owner-verifications/d1", "video"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> realService.deleteVerificationDocument("studentpg/img1", "image"))
                .isInstanceOf(IllegalArgumentException.class);

        when(uploader.upload(any(byte[].class), anyMap())).thenReturn(Map.of(
                "public_id", "studentpg/evil",
                "format", "pdf",
                "resource_type", "raw"
        ));
        assertThatThrownBy(() -> realService.uploadVerificationDocumentBytes(VALID_PDF, "a.pdf", "application/pdf"))
                .isInstanceOf(IOException.class);

        when(uploader.upload(any(byte[].class), anyMap())).thenAnswer(inv -> {
            @SuppressWarnings("unchecked")
            Map<String, Object> opts = inv.getArgument(1);
            return Map.of(
                    "public_id", opts.get("public_id").toString(),
                    "format", "mp4",
                    "resource_type", "video"
            );
        });
        assertThatThrownBy(() -> realService.uploadVerificationDocumentBytes(VALID_PDF, "a.pdf", "application/pdf"))
                .isInstanceOf(IOException.class);
    }

    @Test
    void cloudinaryRemovesNonExpiringSignedUrlFallbackAndPreventsLeakage() throws Exception {
        Cloudinary cloudinary = mock(Cloudinary.class);
        RestTemplate rt = mock(RestTemplate.class);
        CloudinaryService realService = new CloudinaryService(cloudinary, rt);

        when(cloudinary.privateDownload(anyString(), anyString(), anyMap()))
                .thenThrow(new RuntimeException("signing secret-token"));
        assertThatThrownBy(() -> realService.downloadVerificationDocument("studentpg/owner-verifications/d1", "pdf", "raw"))
                .isInstanceOf(IOException.class)
                .hasMessage("Unable to generate secure verification document download URL.");
        assertThatThrownBy(() -> realService.generateShortLivedVerificationDocumentUrl("studentpg/owner-verifications/d1", "pdf", "raw", 300))
                .isInstanceOf(IllegalStateException.class);
        verify(cloudinary, never()).url();

        doReturn("https://res.cloudinary.com/demo/authenticated/secret-sig=XYZ").when(cloudinary)
                .privateDownload(anyString(), anyString(), anyMap());
        when(rt.getForObject(anyString(), eq(byte[].class)))
                .thenThrow(new RuntimeException("https://res.cloudinary.com/demo/authenticated/secret-sig=XYZ"));
        assertThatThrownBy(() -> realService.downloadVerificationDocument("studentpg/owner-verifications/d1", "pdf", "raw"))
                .isInstanceOf(IOException.class)
                .hasMessage("Failed to download verification document.")
                .hasMessageNotContaining("secret-sig")
                .hasMessageNotContaining("cloudinary.com");

        Owner owner = new Owner();
        owner.setId("owner-ret");
        owner.setVerificationDocumentPublicId("studentpg/owner-verifications/d1");
        owner.setVerificationDocumentFormat("pdf");
        owner.setVerificationDocumentResourceType("raw");
        when(ownerRepository.findById("owner-ret")).thenReturn(Optional.of(owner));
        when(cloudinaryService.downloadVerificationDocument("studentpg/owner-verifications/d1", "pdf", "raw"))
                .thenReturn(new byte[0]);
        assertThatThrownBy(() -> adminService.getVerificationDocument("owner-ret"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Unable to retrieve verification document securely.");
        when(cloudinaryService.downloadVerificationDocument("studentpg/owner-verifications/d1", "pdf", "raw"))
                .thenReturn(null);
        assertThatThrownBy(() -> adminService.getVerificationDocument("owner-ret"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Unable to retrieve verification document securely.");

        CloudinaryService defaultRtService = new CloudinaryService(cloudinary);
        RestTemplate defaultRt = (RestTemplate) ReflectionTestUtils.getField(defaultRtService, "restTemplate");
        assertThat(defaultRt).isNotNull();
        assertThat(defaultRt.getRequestFactory().getClass().getSimpleName()).isEqualTo("SimpleClientHttpRequestFactory");
    }

    @Test
    void emailConfigEnforcesJvmCaValidationAndServerIdentityVerification() throws Exception {
        EmailConfig config = new EmailConfig();
        ReflectionTestUtils.setField(config, "host", "smtp-relay.brevo.com");
        ReflectionTestUtils.setField(config, "port", 587);
        ReflectionTestUtils.setField(config, "username", "test-user");
        ReflectionTestUtils.setField(config, "password", "test-pass");

        JavaMailSenderImpl sender = (JavaMailSenderImpl) config.javaMailSender();
        Properties props = sender.getJavaMailProperties();
        assertThat(props.getProperty("mail.smtp.starttls.enable")).isEqualTo("true");
        assertThat(props.getProperty("mail.smtp.starttls.required")).isEqualTo("true");
        assertThat(props.getProperty("mail.smtp.starttls.protocols")).isEqualTo("TLSv1.2 TLSv1.3");
        assertThat(props.getProperty("mail.smtp.ssl.checkserveridentity")).isEqualTo("true");
        assertThat(props.getProperty("mail.smtp.ssl.trust")).isNull();
        assertThat(props.getProperty("mail.smtp.ssl.socketFactory.class")).isNull();

        String appProps = Files.readString(Path.of("src/main/resources/application.properties"));
        assertThat(appProps).doesNotContain("mail.smtp.ssl.trust");
    }

    @Test
    void cloudinaryUploadImageWithMetadataValidatesResponseAndRejectsBadMetadata() throws Exception {
        Cloudinary cloudinary = new Cloudinary(Map.of("cloud_name", CLOUD_NAME, "api_key", "k", "api_secret", "s"));
        Cloudinary spyCloudinary = org.mockito.Mockito.spy(cloudinary);
        Uploader uploader = mock(Uploader.class);
        doReturn(uploader).when(spyCloudinary).uploader();
        CloudinaryService realService = new CloudinaryService(spyCloudinary);
        MockMultipartFile file = new MockMultipartFile("image", "room.png", "image/png", validPng());

        when(uploader.upload(any(byte[].class), anyMap())).thenReturn(Map.of(
                "public_id", "studentpg/valid1",
                "secure_url", "https://res.cloudinary.com/demo/image/upload/v1735000000/studentpg/valid1.png",
                "format", "png",
                "resource_type", "image"
        ));
        CloudinaryService.UploadedPgImage meta = realService.uploadImageWithMetadata(file);
        assertThat(meta.publicId()).isEqualTo("studentpg/valid1");
        assertThat(meta.format()).isEqualTo("png");
        assertThat(meta.resourceType()).isEqualTo("image");

        // Wrong cloud name
        when(uploader.upload(any(byte[].class), anyMap())).thenReturn(Map.of(
                "public_id", "studentpg/valid1",
                "secure_url", "https://res.cloudinary.com/other/image/upload/v1/studentpg/valid1.png",
                "format", "png",
                "resource_type", "image"
        ));
        assertThatThrownBy(() -> realService.uploadImageWithMetadata(file)).isInstanceOf(IOException.class);

        // Unsupported resource_type
        when(uploader.upload(any(byte[].class), anyMap())).thenReturn(Map.of(
                "public_id", "studentpg/valid1",
                "secure_url", "https://res.cloudinary.com/demo/video/upload/v1/studentpg/valid1.mp4",
                "format", "mp4",
                "resource_type", "video"
        ));
        assertThatThrownBy(() -> realService.uploadImageWithMetadata(file)).isInstanceOf(IOException.class);

        // Unsupported format
        when(uploader.upload(any(byte[].class), anyMap())).thenReturn(Map.of(
                "public_id", "studentpg/valid1",
                "secure_url", "https://res.cloudinary.com/demo/image/upload/v1/studentpg/valid1.svg",
                "format", "svg",
                "resource_type", "image"
        ));
        assertThatThrownBy(() -> realService.uploadImageWithMetadata(file)).isInstanceOf(IOException.class);

        // Missing format / reserved folder
        when(uploader.upload(any(byte[].class), anyMap())).thenReturn(Map.of(
                "public_id", "studentpg/issue-reports/bad",
                "secure_url", "https://res.cloudinary.com/demo/image/upload/v1/studentpg/issue-reports/bad.png",
                "resource_type", "image"
        ));
        assertThatThrownBy(() -> realService.uploadImageWithMetadata(file)).isInstanceOf(IOException.class);
    }

    @Test
    void addPGEnforcesExactAuthoritativeMetadataAndRejectsTamperedOrLegacyRecords() {
        authenticate("owner-a", "a@example.com");
        when(cloudinaryService.getCloudName()).thenReturn(CLOUD_NAME);
        PGImage valid1 = validImg("m1");
        PGImage valid2 = validImg("m2");
        PGImage valid3 = validImg("m3");
        when(unassignedRepo.findByPublicId(valid2.getPublicId())).thenReturn(Optional.of(ownedRecord("m2", "owner-a")));
        when(unassignedRepo.findByPublicId(valid3.getPublicId())).thenReturn(Optional.of(ownedRecord("m3", "owner-a")));

        // Tampered version
        when(unassignedRepo.findByPublicId(valid1.getPublicId())).thenReturn(Optional.of(ownedRecord("m1", "owner-a")));
        PG badVersion = basePg(List.of(
                new PGImage(valid1.getPublicId(), "https://res.cloudinary.com/demo/image/upload/v9999999/studentpg/m1.jpg"),
                valid2, valid3));
        assertThatThrownBy(() -> pgService.addPG(badVersion)).isInstanceOf(IllegalArgumentException.class);

        // Tampered extension
        PG badExt = basePg(List.of(
                new PGImage(valid1.getPublicId(), "https://res.cloudinary.com/demo/image/upload/v1735000000/studentpg/m1.png"),
                valid2, valid3));
        assertThatThrownBy(() -> pgService.addPG(badExt)).isInstanceOf(IllegalArgumentException.class);

        // Omitted extension
        PG noExt = basePg(List.of(
                new PGImage(valid1.getPublicId(), "https://res.cloudinary.com/demo/image/upload/v1735000000/studentpg/m1"),
                valid2, valid3));
        assertThatThrownBy(() -> pgService.addPG(noExt)).isInstanceOf(IllegalArgumentException.class);

        // Legacy unassigned record lacking authoritative metadata -> fail closed, never delete record
        when(unassignedRepo.findByPublicId(valid1.getPublicId()))
                .thenReturn(Optional.of(new UnassignedImageUpload(valid1.getPublicId(), "owner-a", Instant.now())));
        assertThatThrownBy(() -> pgService.addPG(basePg(List.of(valid1, valid2, valid3))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("missing verification metadata");

        // Unsupported stored resourceType
        when(unassignedRepo.findByPublicId(valid1.getPublicId()))
                .thenReturn(Optional.of(new UnassignedImageUpload(valid1.getPublicId(), "owner-a", Instant.now(), valid1.getUrl(), "jpg", "video")));
        assertThatThrownBy(() -> pgService.addPG(basePg(List.of(valid1, valid2, valid3))))
                .isInstanceOf(IllegalArgumentException.class);

        verify(unassignedRepo, never()).deleteByPublicIdAndOwnerId(anyString(), anyString());

        // Valid attach constructs PGImage strictly from trusted server-side record
        UnassignedImageUpload trustedRec1 = ownedRecord("m1", "owner-a");
        when(unassignedRepo.findByPublicId(valid1.getPublicId())).thenReturn(Optional.of(trustedRec1));
        when(unassignedRepo.deleteByPublicIdAndOwnerId(anyString(), eq("owner-a"))).thenReturn(1L);
        PG submitted = basePg(List.of(new PGImage(valid1.getPublicId(), valid1.getUrl()), valid2, valid3));
        PGImage clientObj = submitted.getImages().get(0);
        pgService.addPG(submitted);
        ArgumentCaptor<PG> savedPg = ArgumentCaptor.forClass(PG.class);
        verify(pgRepository).save(savedPg.capture());
        assertThat(savedPg.getValue().getImages().get(0)).isNotSameAs(clientObj);
        assertThat(savedPg.getValue().getImages().get(0).getUrl()).isEqualTo(trustedRec1.getUrl());
    }

    @Test
    void adminDeletePGSkipsCloudinaryCleanupWhenUnassignedRepoMissing() throws Exception {
        AdminService noUploadRepoAdminService =
                new AdminService(pgRepository, ownerRepository, cloudinaryService, mongoTemplate, null, featuredPgLockService);
        PG pg = basePg(List.of(validImg("adm-1"), validImg("adm-2"), validImg("adm-3")));
        pg.setId("pg-no-repo");
        when(mongoTemplate.findById("pg-no-repo", PG.class)).thenReturn(pg);
        when(mongoTemplate.findAndRemove(any(Query.class), eq(PG.class))).thenReturn(pg);

        String result = noUploadRepoAdminService.deletePG("pg-no-repo", "legacy");

        assertThat(result).isEqualTo("PG deleted successfully.");
        verify(mongoTemplate).findAndRemove(any(Query.class), eq(PG.class));
        verify(cloudinaryService, never()).deleteImage(anyString());
        verify(pgRepository, never()).existsByImagesPublicId(anyString());
    }

    @Test
    void addPGReturnsConflict409ForAlreadyAssignedImageAndPreserves400And403() {
        authenticate("owner-a", "a@example.com");
        when(cloudinaryService.getCloudName()).thenReturn(CLOUD_NAME);
        com.studentpg.common.exception.GlobalExceptionHandler handler =
                new com.studentpg.common.exception.GlobalExceptionHandler();

        PGImage img1 = validImg("c1");
        PGImage img2 = validImg("c2");
        PGImage img3 = validImg("c3");

        // Already assigned to another PG -> ConflictException (HTTP 409)
        when(pgRepository.existsByImagesPublicId(img1.getPublicId())).thenReturn(true);
        Throwable conflictEx = catchThrowable(() -> pgService.addPG(basePg(List.of(img1, img2, img3))));
        assertThat(conflictEx)
                .isInstanceOf(ConflictException.class)
                .hasMessage("Image is already assigned to another PG listing.");
        assertThat(handler.handleConflict((ConflictException) conflictEx).getStatusCode().value()).isEqualTo(409);

        // Missing ownership record -> AccessDeniedException (HTTP 403)
        when(pgRepository.existsByImagesPublicId(img1.getPublicId())).thenReturn(false);
        when(unassignedRepo.findByPublicId(img1.getPublicId())).thenReturn(Optional.empty());
        Throwable deniedEx = catchThrowable(() -> pgService.addPG(basePg(List.of(img1, img2, img3))));
        assertThat(deniedEx).isInstanceOf(AccessDeniedException.class);
        assertThat(handler.handleAccessDenied((AccessDeniedException) deniedEx).getStatusCode().value()).isEqualTo(403);

        // Invalid input URL -> IllegalArgumentException (HTTP 400)
        Throwable badUrlEx = catchThrowable(() -> pgService.addPG(basePg(List.of(
                new PGImage(img1.getPublicId(), "https://evil.example.com/spoof.jpg"), img2, img3))));
        assertThat(badUrlEx).isInstanceOf(IllegalArgumentException.class);
        assertThat(handler.handleIllegalArgumentException((IllegalArgumentException) badUrlEx).getStatusCode().value()).isEqualTo(400);

        // Legacy missing authoritative metadata -> IllegalStateException (HTTP 400)
        when(unassignedRepo.findByPublicId(img1.getPublicId()))
                .thenReturn(Optional.of(new UnassignedImageUpload(img1.getPublicId(), "owner-a", Instant.now())));
        Throwable legacyEx = catchThrowable(() -> pgService.addPG(basePg(List.of(img1, img2, img3))));
        assertThat(legacyEx)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("missing verification metadata");
        assertThat(handler.handleIllegalStateException((IllegalStateException) legacyEx).getStatusCode().value()).isEqualTo(400);

        verify(unassignedRepo, never()).deleteByPublicIdAndOwnerId(anyString(), anyString());
        verify(pgRepository, never()).save(any(PG.class));
    }
}
