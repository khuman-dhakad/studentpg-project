package com.studentpg.modules.admin.service;

import com.studentpg.common.exception.ConflictException;
import com.studentpg.common.exception.ResourceNotFoundException;
import com.studentpg.common.util.AadhaarUtils;
import com.studentpg.common.util.PGVersionToken;
import com.studentpg.common.util.VerificationDocumentRef;
import com.studentpg.modules.pg.service.FeaturedPgLockService;
import com.studentpg.modules.admin.dto.response.AdminDashboardOverviewResponse;
import com.studentpg.modules.admin.dto.response.AdminDashboardOverviewResponse.*;
import com.studentpg.modules.pg.entity.ApprovalStatus;
import com.studentpg.modules.pg.entity.PG;
import com.studentpg.modules.pg.entity.PGImage;
import com.studentpg.modules.pg.entity.PropertyType;
import com.studentpg.modules.pg.repository.PGRepository;
import com.studentpg.modules.pg.repository.UnassignedImageUploadRepository;
import com.studentpg.modules.owner.entity.Owner;
import com.studentpg.modules.owner.entity.VerificationStatus;
import com.studentpg.modules.owner.repository.OwnerRepository;
import com.studentpg.modules.admin.dto.response.OwnerVerificationAdminResponse;

import org.springframework.cache.annotation.CacheEvict;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.io.IOException;
import java.util.*;

@Service
public class AdminService {

    public static final int MAX_FEATURED_PGS = 6;

    private final PGRepository pgRepository;

        private static final org.slf4j.Logger logger = org.slf4j.LoggerFactory.getLogger(AdminService.class);
    private final OwnerRepository ownerRepository;
    private final com.studentpg.infrastructure.cloudinary.CloudinaryService cloudinaryService;
    private final org.springframework.data.mongodb.core.MongoTemplate mongoTemplate;
    private final UnassignedImageUploadRepository unassignedImageUploadRepository;
    private final FeaturedPgLockService featuredPgLockService;


    /*
     * ============================================================
     * CONSTRUCTOR
     * ============================================================
     */

    @org.springframework.beans.factory.annotation.Autowired
    public AdminService(
            PGRepository pgRepository,
            OwnerRepository ownerRepository,
            com.studentpg.infrastructure.cloudinary.CloudinaryService cloudinaryService,
            org.springframework.data.mongodb.core.MongoTemplate mongoTemplate,
            UnassignedImageUploadRepository unassignedImageUploadRepository,
            FeaturedPgLockService featuredPgLockService
    ) {
        this.pgRepository = pgRepository;
        this.ownerRepository = ownerRepository;
        this.cloudinaryService = cloudinaryService;
        this.mongoTemplate = mongoTemplate;
        this.unassignedImageUploadRepository = unassignedImageUploadRepository;
        this.featuredPgLockService = featuredPgLockService;
    }

    public AdminService(
            PGRepository pgRepository,
            OwnerRepository ownerRepository,
            com.studentpg.infrastructure.cloudinary.CloudinaryService cloudinaryService,
            org.springframework.data.mongodb.core.MongoTemplate mongoTemplate,
            UnassignedImageUploadRepository unassignedImageUploadRepository
    ) {
        this(pgRepository, ownerRepository, cloudinaryService, mongoTemplate, unassignedImageUploadRepository, null);
    }

    public AdminService(
            PGRepository pgRepository,
            OwnerRepository ownerRepository,
            com.studentpg.infrastructure.cloudinary.CloudinaryService cloudinaryService,
            org.springframework.data.mongodb.core.MongoTemplate mongoTemplate
    ) {
        this(pgRepository, ownerRepository, cloudinaryService, mongoTemplate, null, null);
    }

    public AdminService(
            PGRepository pgRepository,
            OwnerRepository ownerRepository
    ) {
        this(pgRepository, ownerRepository, null, null, null, null);
    }

        public List<OwnerVerificationAdminResponse> getOwnerVerifications(String status) {
                VerificationStatus requestedStatus;
                try {
                        requestedStatus = VerificationStatus.valueOf(status.trim().toUpperCase(Locale.ROOT));
                } catch (Exception exception) {
                        throw new IllegalArgumentException("Invalid verification status.");
                }

                return ownerRepository.findByVerificationStatus(requestedStatus).stream()
                                .map(this::toOwnerVerificationResponse)
                                .toList();
        }

    public VerificationDocument getVerificationDocument(String ownerId) {
        return getVerificationDocument(ownerId, null);
    }

    public VerificationDocument getVerificationDocument(String ownerId, String expectedDocumentRef) {
        Owner owner = ownerRepository.findById(ownerId)
                .orElseThrow(() -> new IllegalArgumentException("Owner not found."));

        String currentDocumentRef = VerificationDocumentRef.compute(
                owner.getId(),
                owner.getVerificationDocumentPublicId(),
                owner.getVerificationSubmittedAt()
        );
        if (expectedDocumentRef != null && !expectedDocumentRef.isBlank()) {
            if (!VerificationDocumentRef.isValidFormat(expectedDocumentRef)) {
                throw new IllegalArgumentException("Invalid document reference.");
            }
            if (!VerificationDocumentRef.matches(expectedDocumentRef, currentDocumentRef)) {
                throw new ConflictException("This verification document has changed. Please refresh and review the latest document.");
            }
        }

        // 1. Try private/authenticated Cloudinary storage
        if (owner.getVerificationDocumentPublicId() != null && !owner.getVerificationDocumentPublicId().isBlank()) {
            if (cloudinaryService == null) {
                throw new IllegalStateException("Unable to retrieve verification document securely.");
            }
            try {
                byte[] data = cloudinaryService.downloadVerificationDocument(
                        owner.getVerificationDocumentPublicId(),
                        owner.getVerificationDocumentFormat(),
                        owner.getVerificationDocumentResourceType()
                );
                if (data == null || data.length == 0) {
                    throw new IllegalStateException("Unable to retrieve verification document securely.");
                }
                return new VerificationDocument(
                        data,
                        owner.getVerificationDocumentContentType() != null ? owner.getVerificationDocumentContentType() : "application/pdf",
                        owner.getVerificationDocumentFilename() != null ? owner.getVerificationDocumentFilename() : "verification-document",
                        currentDocumentRef);
            } catch (IllegalStateException ex) {
                throw ex;
            } catch (Exception ex) {
                logger.error("Failed to download KYC document from Cloudinary for owner {} ({})", ownerId, ex.getClass().getSimpleName());
                throw new IllegalStateException("Unable to retrieve verification document securely.");
            }
        }

        // 2. Fallback to in-memory/transient data
        if (owner.getVerificationDocumentData() != null && owner.getVerificationDocumentData().length > 0) {
            return new VerificationDocument(
                    owner.getVerificationDocumentData(),
                    owner.getVerificationDocumentContentType() != null ? owner.getVerificationDocumentContentType() : "application/pdf",
                    owner.getVerificationDocumentFilename() != null ? owner.getVerificationDocumentFilename() : "verification-document",
                    currentDocumentRef);
        }

        // 3. Fallback to legacy MongoDB document binary via MongoTemplate
        if (mongoTemplate != null) {
            org.bson.Document rawDoc = mongoTemplate.findById(ownerId, org.bson.Document.class, "owners");
            if (rawDoc != null && rawDoc.containsKey("verificationDocumentData")) {
                Object rawData = rawDoc.get("verificationDocumentData");
                byte[] data = null;
                if (rawData instanceof org.bson.types.Binary bin) {
                    data = bin.getData();
                } else if (rawData instanceof byte[] b) {
                    data = b;
                }
                if (data != null && data.length > 0) {
                    return new VerificationDocument(
                            data,
                            owner.getVerificationDocumentContentType() != null ? owner.getVerificationDocumentContentType() : "application/pdf",
                            owner.getVerificationDocumentFilename() != null ? owner.getVerificationDocumentFilename() : "verification-document",
                            currentDocumentRef);
                }
            }
        }

        throw new IllegalArgumentException("Verification document not found.");
    }

        @CacheEvict(
                value = {"approvedPgs", "pgDetails", "searchSuggestions", "pgSearch"},
                allEntries = true
        )
        public String approveOwnerVerification(String ownerId, String expectedDocumentRef) {
                reviewOwnerVerificationAtomically(ownerId, expectedDocumentRef, VerificationStatus.VERIFIED, null);
                return "Owner verification approved successfully.";
        }

        @CacheEvict(
                value = {"approvedPgs", "pgDetails", "searchSuggestions", "pgSearch"},
                allEntries = true
        )
        public String rejectOwnerVerification(String ownerId, String reason, String expectedDocumentRef) {
                if (reason == null || reason.isBlank()) {
                        throw new IllegalArgumentException("Rejection reason is required.");
                }
                reviewOwnerVerificationAtomically(ownerId, expectedDocumentRef, VerificationStatus.REJECTED, reason.trim());
                return "Owner verification rejected.";
        }

        private void reviewOwnerVerificationAtomically(
                String ownerId,
                String expectedDocumentRef,
                VerificationStatus targetStatus,
                String trimmedReason
        ) {
                if (mongoTemplate == null) {
                        throw new IllegalStateException("Owner verification persistence is unavailable.");
                }
                if (ownerId == null || ownerId.isBlank()) {
                        throw new IllegalArgumentException("Owner ID is required.");
                }
                if (!VerificationDocumentRef.isValidFormat(expectedDocumentRef)) {
                        throw new IllegalArgumentException("Invalid document reference.");
                }

                String trimmedId = ownerId.trim();
                Owner snapshot = ownerRepository.findById(trimmedId)
                        .orElseThrow(() -> new IllegalArgumentException("Owner not found."));

                String snapshotRef = VerificationDocumentRef.compute(
                        snapshot.getId(),
                        snapshot.getVerificationDocumentPublicId(),
                        snapshot.getVerificationSubmittedAt()
                );
                if (snapshot.getVerificationStatus() != VerificationStatus.PENDING
                        || !VerificationDocumentRef.matches(expectedDocumentRef, snapshotRef)) {
                        throw new ConflictException("This verification document has changed or was already reviewed. Please refresh and review the latest document.");
                }

                Instant now = Instant.now();
                org.springframework.data.mongodb.core.query.Query query =
                        new org.springframework.data.mongodb.core.query.Query(
                                org.springframework.data.mongodb.core.query.Criteria.where("_id").is(trimmedId)
                                        .and("verificationStatus").is(VerificationStatus.PENDING)
                                        .and("verificationDocumentPublicId").is(snapshot.getVerificationDocumentPublicId())
                                        .and("verificationSubmittedAt").is(snapshot.getVerificationSubmittedAt()));
                org.springframework.data.mongodb.core.query.Update update =
                        new org.springframework.data.mongodb.core.query.Update()
                                .set("verificationStatus", targetStatus)
                                .set("verificationReviewedAt", now)
                                .set("verifiedAt", targetStatus == VerificationStatus.VERIFIED ? now : null)
                                .set("verificationReviewedBy", getCurrentAdminEmail())
                                .set("verificationRejectionReason", targetStatus == VerificationStatus.REJECTED ? trimmedReason : null);

                Owner updated = mongoTemplate.findAndModify(
                        query,
                        update,
                        org.springframework.data.mongodb.core.FindAndModifyOptions.options().returnNew(true),
                        Owner.class
                );
                if (updated == null) {
                        throw new ConflictException("This verification document has changed or was already reviewed. Please refresh and review the latest document.");
                }
        }

            private OwnerVerificationAdminResponse toOwnerVerificationResponse(Owner owner) {
        String secureDocumentUrl = "/api/admin/owner-verifications/" + owner.getId() + "/document";
        String documentRef = VerificationDocumentRef.compute(
                owner.getId(),
                owner.getVerificationDocumentPublicId(),
                owner.getVerificationSubmittedAt()
        );
        String displayedDocumentNumber = "AADHAAR".equalsIgnoreCase(owner.getVerificationDocumentType())
                ? com.studentpg.common.util.AadhaarUtils.mask(owner.getVerificationDocumentNumber())
                : owner.getVerificationDocumentNumber();
        return new OwnerVerificationAdminResponse(
                owner.getId(), owner.getName(), owner.getEmail(), owner.getPhone(),
                owner.getVerificationLegalName(), owner.getVerificationDocumentType(),
                displayedDocumentNumber, secureDocumentUrl, documentRef,
                owner.getVerificationStatus(), owner.getVerificationSubmittedAt(),
                owner.getVerificationReviewedAt(), owner.getVerificationReviewedBy(),
                owner.getVerificationRejectionReason());
    }

        public record VerificationDocument(byte[] data, String contentType, String filename, String documentRef) {
                public VerificationDocument(byte[] data, String contentType, String filename) {
                        this(data, contentType, filename, "");
                }
        }


    /*
     * ============================================================
     * GET CURRENT ADMIN IDENTITY
     * ============================================================
     */

    private String getCurrentAdminEmail() {

        Authentication authentication =

                SecurityContextHolder
                        .getContext()
                        .getAuthentication();


        if (

                authentication == null

                        ||

                !authentication.isAuthenticated()

        ) {

            throw new IllegalStateException(

                    "Authenticated admin not found"

            );
        }


        String adminEmail =

                authentication.getName();


        if (

                adminEmail == null

                        ||

                adminEmail.trim().isEmpty()

        ) {

            throw new IllegalStateException(

                    "Admin identity not found"

            );
        }


        return adminEmail
                .trim()
                .toLowerCase(Locale.ROOT);
    }


    /*
     * ============================================================
     * GET PENDING PGs
     * ============================================================
     */

    public Page<PG> getPendingPGs(Pageable pageable) {
        return pgRepository.findByApprovalStatus(ApprovalStatus.PENDING, pageable)
                .map(this::enrichPGForAdmin);
    }

    private PG enrichPGForAdmin(PG pg) {
        if (pg == null || pg.getOwnerId() == null || pg.getOwnerId().isBlank()) {
            return pg;
        }
        ownerRepository.findById(pg.getOwnerId()).ifPresent(owner -> {
            pg.setOwnerName(owner.getName());
            pg.setOwnerPhone(owner.getPhone());
            pg.setOwnerVerificationStatus(
                    owner.getVerificationStatus() != null ? owner.getVerificationStatus().name() : null
            );
            pg.setOwnerMaskedAadhaar(
                    "AADHAAR".equalsIgnoreCase(owner.getVerificationDocumentType())
                            ? AadhaarUtils.mask(owner.getVerificationDocumentNumber())
                            : AadhaarUtils.mask(owner.getVerificationDocumentNumber())
            );
        });
        return pg;
    }

    /*
     * ============================================================
     * APPROVE PG
     * ============================================================
     */

    @CacheEvict(
            value = {"approvedPgs", "pgDetails", "searchSuggestions", "pgSearch"},
            allEntries = true
    )
    public String approvePG(String id) {
        return approvePG(id, (PGVersionToken.Expectation) null);
    }

    @CacheEvict(
            value = {"approvedPgs", "pgDetails", "searchSuggestions", "pgSearch"},
            allEntries = true
    )
    public String approvePG(String id, PGVersionToken.Expectation expectedVersion) {
        if (id == null || id.trim().isEmpty()) {
            throw new IllegalArgumentException("PG ID is required.");
        }
        if (expectedVersion == null) {
            throw new ConflictException(PGVersionToken.MISSING_VERSION_MESSAGE);
        }
        if (featuredPgLockService == null) {
            throw new IllegalStateException("Featured listing transaction infrastructure is unavailable.");
        }

        String trimmedId = id.trim();
        String adminEmail = getCurrentAdminEmail();
        featuredPgLockService.executeInFeaturedTransaction(mt -> {
            PG pg = mt.findById(trimmedId, PG.class);
            if (pg == null) {
                throw new ResourceNotFoundException("PG not found.");
            }
            PGVersionToken.assertMatches(pg, expectedVersion);
            if (pg.getApprovalStatus() != ApprovalStatus.PENDING) {
                throw new IllegalStateException("Only pending PG listings can be approved.");
            }

            org.springframework.data.mongodb.core.query.Update update =
                    new org.springframework.data.mongodb.core.query.Update()
                            .set("approvalStatus", ApprovalStatus.APPROVED)
                            .set("published", true)
                            .set("approvedBy", adminEmail)
                            .set("approvedAt", Instant.now())
                            .set("rejectionReason", null)
                            .set("rejectedAt", null)
                            .set("rejectedBy", null)
                            // Reapproval must never automatically restore featured status.
                            .set("isFeatured", false)
                            .set("featuredUntil", null);
            expectedVersion.applyNextVersion(update);

            PG updated = mt.findAndModify(
                    org.springframework.data.mongodb.core.query.Query.query(
                            new org.springframework.data.mongodb.core.query.Criteria().andOperator(
                                    org.springframework.data.mongodb.core.query.Criteria.where("_id").is(trimmedId),
                                    expectedVersion.toMongoCriteria(),
                                    org.springframework.data.mongodb.core.query.Criteria.where("approvalStatus").is(ApprovalStatus.PENDING)
                            )
                    ),
                    update,
                    org.springframework.data.mongodb.core.FindAndModifyOptions.options().returnNew(true),
                    PG.class
            );
            if (updated == null) {
                throw new ConflictException(PGVersionToken.STALE_VERSION_MESSAGE);
            }
            return updated;
        });
        return "PG approved successfully";
    }

    /*
     * ============================================================
     * REJECT PG
     * ============================================================
     */

    @CacheEvict(
            value = {"approvedPgs", "pgDetails", "searchSuggestions", "pgSearch"},
            allEntries = true
    )
    public String rejectPG(String id, String reason) {
        return rejectPG(id, reason, null);
    }

    @CacheEvict(
            value = {"approvedPgs", "pgDetails", "searchSuggestions", "pgSearch"},
            allEntries = true
    )
    public String rejectPG(String id, String reason, PGVersionToken.Expectation expectedVersion) {
        if (id == null || id.trim().isEmpty()) {
            throw new IllegalArgumentException("PG ID is required.");
        }
        if (reason == null || reason.trim().isEmpty()) {
            throw new IllegalArgumentException("Rejection reason is required.");
        }
        if (expectedVersion == null) {
            throw new ConflictException(PGVersionToken.MISSING_VERSION_MESSAGE);
        }
        if (featuredPgLockService == null) {
            throw new IllegalStateException("Featured listing transaction infrastructure is unavailable.");
        }

        String trimmedId = id.trim();
        String trimmedReason = reason.trim();
        String adminEmail = getCurrentAdminEmail();
        featuredPgLockService.executeInFeaturedTransaction(mt -> {
            PG pg = mt.findById(trimmedId, PG.class);
            if (pg == null) {
                throw new ResourceNotFoundException("PG not found.");
            }
            PGVersionToken.assertMatches(pg, expectedVersion);
            if (pg.getApprovalStatus() != ApprovalStatus.PENDING) {
                throw new IllegalStateException("Only pending PG listings can be rejected.");
            }

            org.springframework.data.mongodb.core.query.Update update =
                    new org.springframework.data.mongodb.core.query.Update()
                            .set("approvalStatus", ApprovalStatus.REJECTED)
                            .set("published", false)
                            // Rejection atomically clears featured status and releases capacity.
                            .set("isFeatured", false)
                            .set("featuredUntil", null)
                            .set("rejectionReason", trimmedReason)
                            .set("rejectedAt", Instant.now())
                            .set("rejectedBy", adminEmail)
                            .set("approvedBy", null)
                            .set("approvedAt", null);
            expectedVersion.applyNextVersion(update);

            PG updated = mt.findAndModify(
                    org.springframework.data.mongodb.core.query.Query.query(
                            new org.springframework.data.mongodb.core.query.Criteria().andOperator(
                                    org.springframework.data.mongodb.core.query.Criteria.where("_id").is(trimmedId),
                                    expectedVersion.toMongoCriteria(),
                                    org.springframework.data.mongodb.core.query.Criteria.where("approvalStatus").is(ApprovalStatus.PENDING)
                            )
                    ),
                    update,
                    org.springframework.data.mongodb.core.FindAndModifyOptions.options().returnNew(true),
                    PG.class
            );
            if (updated == null) {
                throw new ConflictException(PGVersionToken.STALE_VERSION_MESSAGE);
            }
            return updated;
        });
        return "PG rejected successfully";
    }


    /*
     * ============================================================
     * ADMIN STATS
     * ============================================================
     */

    public Map<String, Long> getAdminStats() {

        Map<String, Long> stats =

                new HashMap<>();


        stats.put(

                "total",

                pgRepository.count()

        );


        stats.put(

                "approved",

                pgRepository.countByApprovalStatus(
                                ApprovalStatus.APPROVED
                        )

        );


        stats.put(

                "pending",

                pgRepository.countByApprovalStatus(

                        ApprovalStatus.PENDING

                )

        );


        stats.put(
                "rejected",
                pgRepository.countByApprovalStatus(ApprovalStatus.REJECTED)
        );
        stats.put("featured", pgRepository.countByIsFeaturedTrue());

        return stats;
    }

    /*
     * ============================================================
     * ADMIN DASHBOARD OVERVIEW
     * ============================================================
     */

    public AdminDashboardOverviewResponse getDashboardOverview() {
        long totalPgs = pgRepository.count();
        long approvedPgs = pgRepository.countByApprovalStatus(ApprovalStatus.APPROVED);
        long pendingApprovals = pgRepository.countByApprovalStatus(ApprovalStatus.PENDING);
        long rejectedPgs = pgRepository.countByApprovalStatus(ApprovalStatus.REJECTED);
        long draftPgs = Math.max(0, totalPgs - (approvedPgs + pendingApprovals + rejectedPgs));
        long totalOwners = ownerRepository.count();
        long totalStudents = 0L;

        double pgsGrowth = 0.0;
        double ownersGrowth = 0.0;
        double studentsGrowth = 0.0;

        Instant startOfToday = ZonedDateTime.now(ZoneId.of("Asia/Kolkata"))
                .truncatedTo(ChronoUnit.DAYS)
                .toInstant();

        List<PG> allPgs = pgRepository.findAll();

        long newApprovalsToday = allPgs.stream()
                .filter(p -> p.getApprovalStatus() == ApprovalStatus.PENDING)
                .filter(p -> p.getSubmittedAt() != null && p.getSubmittedAt().isAfter(startOfToday))
                .count();

        // Monthly trends over last 8 months
        List<MonthlyTrendItem> listingsTrend = new ArrayList<>();
        ZonedDateTime now = ZonedDateTime.now(ZoneId.of("Asia/Kolkata"));
        String[] monthNames = {"Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"};

        for (int i = 7; i >= 0; i--) {
            ZonedDateTime mTime = now.minusMonths(i);
            int mYear = mTime.getYear();
            int mMonthValue = mTime.getMonthValue();
            String mName = monthNames[mMonthValue - 1];

            long count = allPgs.stream()
                    .filter(p -> {
                        Instant sub = p.getSubmittedAt();
                        if (sub == null) return false;
                        ZonedDateTime pTime = sub.atZone(ZoneId.of("Asia/Kolkata"));
                        return pTime.getYear() == mYear && pTime.getMonthValue() == mMonthValue;
                    })
                    .count();

            listingsTrend.add(new MonthlyTrendItem(mName, mYear, count));
        }

        // Top Localities aggregation
        Map<String, Long> localityCounts = new LinkedHashMap<>();
        for (PG p : allPgs) {
            String loc = p.getLandmark();
            if (loc == null || loc.isBlank()) {
                loc = p.getAddress();
            }
            if (loc != null && !loc.isBlank()) {
                String clean = loc.split(",")[0].trim();
                localityCounts.put(clean, localityCounts.getOrDefault(clean, 0L) + 1);
            }
        }

        List<LocalityStatItem> topLocalities = new ArrayList<>();
        int rank = 1;

        List<Map.Entry<String, Long>> sortedLocalities = localityCounts.entrySet().stream()
                .sorted((a, b) -> Long.compare(b.getValue(), a.getValue()))
                .limit(5)
                .toList();

        for (Map.Entry<String, Long> entry : sortedLocalities) {
            long c = entry.getValue();
            double pct = totalPgs > 0 ? Math.min(100.0, Math.round((c * 100.0 / totalPgs) * 10.0) / 10.0) : 0.0;
            topLocalities.add(new LocalityStatItem(rank++, entry.getKey(), c, pct));
        }

        // Pending Listings with Owner details
        List<PendingPGItem> pendingListings = new ArrayList<>();
        Page<PG> pendingPage = pgRepository.findByApprovalStatus(
                ApprovalStatus.PENDING,
                PageRequest.of(0, 10, Sort.by(Sort.Direction.DESC, "submittedAt"))
        );

        for (PG p : pendingPage.getContent()) {
            String ownerName = "Property Owner";
            if (p.getOwnerId() != null) {
                ownerName = ownerRepository.findById(p.getOwnerId())
                        .map(Owner::getName)
                        .orElse("Property Owner");
            }
            String thumb = (p.getImages() != null && !p.getImages().isEmpty())
                    ? p.getImages().get(0).getUrl()
                    : null;
            String locality = (p.getLandmark() != null && !p.getLandmark().isBlank())
                    ? p.getLandmark()
                    : (p.getAddress() != null ? p.getAddress().split(",")[0].trim() : "Bhopal");
            String rentFormatted = p.getRent() != null
                    ? "₹" + p.getRent().toPlainString() + " / month"
                    : "Rent not specified";

            pendingListings.add(new PendingPGItem(
                    p.getId(),
                    p.getVersion(),
                    p.getPgName() != null ? p.getPgName() : "Unnamed Listing",
                    ownerName,
                    locality,
                    p.getCity() != null ? p.getCity() : "Bhopal",
                    rentFormatted,
                    p.getSubmittedAt(),
                    thumb
            ));
        }

        // Recent Activity Feed
        List<RecentActivityItem> recentActivities = new ArrayList<>();

        return new AdminDashboardOverviewResponse(
                totalPgs,
                totalOwners,
                totalStudents,
                pendingApprovals,
                approvedPgs,
                rejectedPgs,
                draftPgs,
                pgsGrowth,
                ownersGrowth,
                studentsGrowth,
                newApprovalsToday,
                listingsTrend,
                topLocalities,
                recentActivities,
                pendingListings
        );
    }


    /*
     * ============================================================
     * GET PGs BY STATUS
     * ============================================================
     */

  public Page<PG> getAllPGsByStatus(
        String status,
        Pageable pageable
) {
    Page<PG> page;
    if (status == null
            || status.trim().isEmpty()
            || status.equalsIgnoreCase("ALL")) {
        page = pgRepository.findAll(pageable);
    } else {
        String normalizedStatus = status.trim().toUpperCase(Locale.ROOT);
        ApprovalStatus approvalStatus;
        try {
            approvalStatus = ApprovalStatus.valueOf(normalizedStatus);
        } catch (IllegalArgumentException e) {
            return Page.empty(pageable);
        }
        page = pgRepository.findByApprovalStatus(approvalStatus, pageable);
    }
    return page.map(this::enrichPGForAdmin);
}

public PG getPGById(String id) {
    if (id == null || id.trim().isBlank()) {
        throw new IllegalArgumentException("PG ID is required.");
    }
    PG pg = pgRepository
            .findById(id.trim())
            .orElseThrow(() -> new ResourceNotFoundException("PG not found."));
    return enrichPGForAdmin(pg);
}

@CacheEvict(
        value = {"approvedPgs", "pgDetails", "searchSuggestions", "pgSearch"},
        allEntries = true
)
public PG createPG(PG pg) {
    if (pg == null) {
        throw new IllegalArgumentException("PG data is required.");
    }
    pg.setId(null);
    pg.setVersion(null);
    if (pg.getPropertyType() == null) {
        pg.setPropertyType(PropertyType.PG);
    }
    if (pg.getApprovalStatus() == null) {
        pg.setApprovalStatus(ApprovalStatus.PENDING);
    }
    if (pg.getSubmittedAt() == null) {
        pg.setSubmittedAt(Instant.now());
    }
    validateAdminPgImages(pg.getImages(), List.of());
    pg.setLocation(com.studentpg.modules.pg.service.PGService.resolveValidatedLocation(pg, null));
    pg.setContactPhone(null);
    pg.setConfirmContactPhone(null);
    pg.setAadhaarNumber(null);

    PG saved;
    if (pg.isFeatured()) {
        if (featuredPgLockService == null) {
            throw new IllegalStateException("Featured listing transaction infrastructure is unavailable.");
        }
        saved = featuredPgLockService.executeInFeaturedTransaction(mt -> {
            featuredPgLockService.assertEligibleToBeFeatured(mt, pg);
            if (featuredPgLockService.countFeatured(mt) >= MAX_FEATURED_PGS) {
                throw new ConflictException(
                        "Maximum " + MAX_FEATURED_PGS + " featured PGs allowed. Please unfeature one first.");
            }
            return mt.insert(pg);
        });
    } else {
        pg.setFeaturedUntil(null);
        saved = pgRepository.save(pg);
    }
    return enrichPGForAdmin(saved);
}

@CacheEvict(
        value = {"approvedPgs", "pgDetails", "searchSuggestions", "pgSearch"},
        allEntries = true
)
public PG updatePG(String id, PG updatedPG) {
    return updatePG(id, updatedPG, null);
}

@CacheEvict(
        value = {"approvedPgs", "pgDetails", "searchSuggestions", "pgSearch"},
        allEntries = true
)
public PG updatePG(String id, PG updatedPG, String expectedVersionParam) {
    if (id == null || id.trim().isBlank()) {
        throw new IllegalArgumentException("PG ID is required.");
    }
    if (updatedPG == null) {
        throw new IllegalArgumentException("PG data is required.");
    }
    PGVersionToken.Expectation expected =
            PGVersionToken.resolveForUpdate(expectedVersionParam, updatedPG.getVersion());
    if (featuredPgLockService == null) {
        throw new IllegalStateException("Featured listing transaction infrastructure is unavailable.");
    }

    String trimmedId = id.trim();
    PG saved = featuredPgLockService.executeInFeaturedTransaction(mt -> {
        PG existing = mt.findById(trimmedId, PG.class);
        if (existing == null) {
            throw new ResourceNotFoundException("PG not found.");
        }
        PGVersionToken.assertMatches(existing, expected);

        if (updatedPG.isFeatured() && !existing.isFeatured()) {
            featuredPgLockService.assertEligibleToBeFeatured(mt, existing);
            if (featuredPgLockService.countFeatured(mt) >= MAX_FEATURED_PGS) {
                throw new ConflictException(
                        "Maximum " + MAX_FEATURED_PGS + " featured PGs allowed. Please unfeature one first.");
            }
        }

        if (updatedPG.getImages() != null && !updatedPG.getImages().isEmpty()) {
            validateAdminPgImages(updatedPG.getImages(), existing.getImages());
        }

        existing.setPgName(updatedPG.getPgName());
        existing.setDescription(updatedPG.getDescription());
        existing.setAddress(updatedPG.getAddress());
        existing.setLandmark(updatedPG.getLandmark());
        existing.setCity(updatedPG.getCity());
        existing.setState(updatedPG.getState());
        existing.setPincode(updatedPG.getPincode());
        // Preserve existing GeoJSON location when update omits location fields; validate explicit changes/removals.
        existing.setLocation(
                com.studentpg.modules.pg.service.PGService.resolveValidatedLocation(updatedPG, existing.getLocation()));
        existing.setCategory(updatedPG.getCategory());
        existing.setGender(updatedPG.getGender());
        existing.setRoomType(updatedPG.getRoomType());
        existing.setPropertyType(updatedPG.getPropertyType() != null ? updatedPG.getPropertyType() : PropertyType.PG);
        if (updatedPG.getRoomPricing() != null && !updatedPG.getRoomPricing().isEmpty()) {
            existing.setRoomPricing(updatedPG.getRoomPricing());
        }
        if (updatedPG.getRent() != null) {
            existing.setRent(updatedPG.getRent());
        }
        if (updatedPG.getSecurityDeposit() != null) {
            existing.setSecurityDeposit(updatedPG.getSecurityDeposit());
        }
        if (updatedPG.getNoticePeriod() != null) {
            existing.setNoticePeriod(updatedPG.getNoticePeriod());
        }
        existing.setFoodAvailable(updatedPG.isFoodAvailable());
        existing.setWifiAvailable(updatedPG.isWifiAvailable());
        existing.setParkingAvailable(updatedPG.isParkingAvailable());
        existing.setLaundryAvailable(updatedPG.isLaundryAvailable());
        existing.setAcAvailable(updatedPG.isAcAvailable());
        existing.setPowerBackup(updatedPG.isPowerBackup());
        existing.setFeatured(updatedPG.isFeatured());
        existing.setFeaturedUntil(updatedPG.isFeatured() ? updatedPG.getFeaturedUntil() : null);
        if (updatedPG.getImages() != null && !updatedPG.getImages().isEmpty()) {
            existing.setImages(updatedPG.getImages());
        }
        return mt.save(existing);
    });
    return enrichPGForAdmin(saved);
}

private void validateAdminPgImages(List<PGImage> submittedImages, List<PGImage> existingImages) {
    if (submittedImages == null || submittedImages.isEmpty()) {
        return;
    }
    java.util.Map<String, PGImage> existingByPublicId = new java.util.HashMap<>();
    if (existingImages != null) {
        for (PGImage existing : existingImages) {
            if (existing != null && existing.getPublicId() != null && !existing.getPublicId().isBlank()) {
                existingByPublicId.put(existing.getPublicId(), existing);
            }
        }
    }
    java.util.Set<String> seenPublicIds = new java.util.HashSet<>();
    String cloudName = cloudinaryService != null ? cloudinaryService.getCloudName() : null;
    for (PGImage img : submittedImages) {
        if (img == null || img.getPublicId() == null || img.getPublicId().isBlank()
                || img.getUrl() == null || img.getUrl().isBlank()) {
            throw new IllegalArgumentException("Invalid image entry.");
        }
        String publicId = img.getPublicId();
        if (!seenPublicIds.add(publicId)) {
            throw new IllegalArgumentException("Duplicate image public IDs are not allowed.");
        }
        PGImage unchanged = existingByPublicId.get(publicId);
        if (unchanged != null) {
            if (!java.util.Objects.equals(unchanged.getUrl(), img.getUrl())) {
                throw new IllegalArgumentException("Modifying existing image URLs is not allowed.");
            }
            continue;
        }
        if (!com.studentpg.modules.pg.service.PGService.isSafePgAssetPublicId(publicId)
                || !com.studentpg.modules.pg.service.PGService.isValidPgImageUrl(publicId, img.getUrl(), cloudName)) {
            throw new IllegalArgumentException("Invalid image URL or public ID.");
        }
        if (unassignedImageUploadRepository == null) {
            throw new IllegalStateException("Image ownership verification is unavailable.");
        }
        if (unassignedImageUploadRepository.findByPublicId(publicId).isPresent()) {
            throw new org.springframework.security.access.AccessDeniedException(
                    "Administrators cannot attach an owner's unassigned upload.");
        }
        if (pgRepository.existsByImagesPublicId(publicId)) {
            throw new ConflictException("Image is already assigned to another PG listing.");
        }
        // Admin UI has no authorized image upload workflow; block arbitrary unowned new attachments.
        throw new IllegalArgumentException("Attaching new images requires an authorized owner upload.");
    }
}

@CacheEvict(
        value = {"approvedPgs", "pgDetails", "searchSuggestions", "pgSearch"},
        allEntries = true
)
public PG setPublished(String id, boolean published) {
    return setPublished(id, published, null);
}

@CacheEvict(
        value = {"approvedPgs", "pgDetails", "searchSuggestions", "pgSearch"},
        allEntries = true
)
public PG setPublished(String id, boolean published, PGVersionToken.Expectation expectedVersion) {
    if (id == null || id.trim().isBlank()) {
        throw new IllegalArgumentException("PG ID is required.");
    }
    if (expectedVersion == null) {
        throw new ConflictException(PGVersionToken.MISSING_VERSION_MESSAGE);
    }
    if (featuredPgLockService == null) {
        throw new IllegalStateException("Featured listing transaction infrastructure is unavailable.");
    }

    String trimmedId = id.trim();
    PG saved = featuredPgLockService.executeInFeaturedTransaction(mt -> {
        PG pg = mt.findById(trimmedId, PG.class);
        if (pg == null) {
            throw new ResourceNotFoundException("PG not found.");
        }
        PGVersionToken.assertMatches(pg, expectedVersion);
        if (published && pg.getApprovalStatus() != ApprovalStatus.APPROVED) {
            throw new IllegalStateException("Only approved PG listings can be published.");
        }

        org.springframework.data.mongodb.core.query.Update update =
                new org.springframework.data.mongodb.core.query.Update()
                        .set("published", published);
        if (!published) {
            // Unpublishing atomically clears featured status and releases capacity.
            update.set("isFeatured", false).set("featuredUntil", null);
        }
        expectedVersion.applyNextVersion(update);

        PG updated = mt.findAndModify(
                org.springframework.data.mongodb.core.query.Query.query(
                        new org.springframework.data.mongodb.core.query.Criteria().andOperator(
                                org.springframework.data.mongodb.core.query.Criteria.where("_id").is(trimmedId),
                                expectedVersion.toMongoCriteria()
                        )
                ),
                update,
                org.springframework.data.mongodb.core.FindAndModifyOptions.options().returnNew(true),
                PG.class
        );
        if (updated == null) {
            throw new ConflictException(PGVersionToken.STALE_VERSION_MESSAGE);
        }
        return updated;
    });
    return enrichPGForAdmin(saved);
}

@CacheEvict(
        value = {"approvedPgs", "pgDetails", "searchSuggestions", "pgSearch"},
        allEntries = true
)
public PG setFeatured(String id, boolean featured) {
    return setFeatured(id, featured, null);
}

@CacheEvict(
        value = {"approvedPgs", "pgDetails", "searchSuggestions", "pgSearch"},
        allEntries = true
)
public PG setFeatured(String id, boolean featured, PGVersionToken.Expectation expectedVersion) {
    if (id == null || id.trim().isBlank()) {
        throw new IllegalArgumentException("PG ID is required.");
    }
    if (expectedVersion == null) {
        throw new ConflictException(PGVersionToken.MISSING_VERSION_MESSAGE);
    }
    if (featuredPgLockService == null) {
        throw new IllegalStateException("Featured listing transaction infrastructure is unavailable.");
    }

    String trimmedId = id.trim();
    PG saved = featuredPgLockService.executeInFeaturedTransaction(mt -> {
        PG pg = mt.findById(trimmedId, PG.class);
        if (pg == null) {
            throw new ResourceNotFoundException("PG not found.");
        }
        PGVersionToken.assertMatches(pg, expectedVersion);

        if (featured) {
            featuredPgLockService.assertEligibleToBeFeatured(mt, pg);
            if (pg.isFeatured()) {
                // Idempotent re-feature must not consume additional capacity.
                return pg;
            }
            long currentFeatured = featuredPgLockService.countFeatured(mt);
            if (currentFeatured >= MAX_FEATURED_PGS) {
                throw new ConflictException(
                        "Maximum " + MAX_FEATURED_PGS + " featured PGs allowed. Please unfeature one before adding another."
                );
            }
        }

        org.springframework.data.mongodb.core.query.Update update =
                new org.springframework.data.mongodb.core.query.Update()
                        .set("isFeatured", featured);
        if (!featured) {
            update.set("featuredUntil", null);
        }
        expectedVersion.applyNextVersion(update);

        PG updated = mt.findAndModify(
                org.springframework.data.mongodb.core.query.Query.query(
                        new org.springframework.data.mongodb.core.query.Criteria().andOperator(
                                org.springframework.data.mongodb.core.query.Criteria.where("_id").is(trimmedId),
                                expectedVersion.toMongoCriteria()
                        )
                ),
                update,
                org.springframework.data.mongodb.core.FindAndModifyOptions.options().returnNew(true),
                PG.class
        );
        if (updated == null) {
            throw new ConflictException(PGVersionToken.STALE_VERSION_MESSAGE);
        }
        return updated;
    });
    return enrichPGForAdmin(saved);
}

@CacheEvict(
        value = {"approvedPgs", "pgDetails", "searchSuggestions", "pgSearch"},
        allEntries = true
)
public String deletePG(String id) {
    return deletePG(id, null);
}

@CacheEvict(
        value = {"approvedPgs", "pgDetails", "searchSuggestions", "pgSearch"},
        allEntries = true
)
public String deletePG(String id, String expectedVersionRaw) {
    if (id == null || id.trim().isBlank()) {
        throw new IllegalArgumentException("PG ID is required.");
    }
    PGVersionToken.Expectation expected = PGVersionToken.parseRequired(expectedVersionRaw);
    if (featuredPgLockService == null) {
        throw new IllegalStateException("Featured listing transaction infrastructure is unavailable.");
    }

    String trimmedId = id.trim();
    PG removed = featuredPgLockService.executeInFeaturedTransaction(mt -> {
        PG pg = mt.findById(trimmedId, PG.class);
        if (pg == null) {
            throw new ResourceNotFoundException("PG not found.");
        }
        PGVersionToken.assertMatches(pg, expected);

        PG deleted = mt.findAndRemove(
                org.springframework.data.mongodb.core.query.Query.query(
                        new org.springframework.data.mongodb.core.query.Criteria().andOperator(
                                org.springframework.data.mongodb.core.query.Criteria.where("_id").is(trimmedId),
                                expected.toMongoCriteria()
                        )
                ),
                PG.class
        );
        if (deleted == null) {
            throw new ConflictException(PGVersionToken.STALE_VERSION_MESSAGE);
        }
        return deleted;
    });

    // External Cloudinary cleanup runs strictly AFTER transaction commit succeeds.
    if (cloudinaryService != null && unassignedImageUploadRepository != null && removed.getImages() != null) {
        for (PGImage img : removed.getImages()) {
            if (img != null && img.getPublicId() != null && !img.getPublicId().isBlank()
                    && com.studentpg.modules.pg.service.PGService.isSafePgAssetPublicId(img.getPublicId())) {
                try {
                    boolean referencedByUpload =
                            unassignedImageUploadRepository.findByPublicId(img.getPublicId()).isPresent();
                    if (!pgRepository.existsByImagesPublicId(img.getPublicId()) && !referencedByUpload) {
                        cloudinaryService.deleteImage(img.getPublicId());
                    }
                } catch (Exception ex) {
                    logger.warn("Failed to delete Cloudinary image for PG {} ({})",
                            id, ex.getClass().getSimpleName());
                }
            }
        }
    } else if (cloudinaryService != null && unassignedImageUploadRepository == null
            && removed.getImages() != null && !removed.getImages().isEmpty()) {
        logger.warn("Skipping Cloudinary image cleanup for deleted PG {} because upload ownership repository is unavailable.",
                id);
    }

    return "PG deleted successfully.";
}

    /*
     * ============================================================
     * SEARCH SUGGESTIONS
     * ============================================================
     */

   public List<String> getSearchSuggestions(
        String query
) {

    if (query == null || query.trim().isBlank()) {
        return List.of();
    }

    return pgRepository
        .findTop8ByApprovalStatusAndPgNameContainingIgnoreCase(
        ApprovalStatus.APPROVED,
        query.trim()
)
        .stream()
        .map(PG::getPgName)
        .distinct()
        .toList();
}
}