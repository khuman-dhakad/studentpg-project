package com.studentpg.modules.pg.service;

import com.studentpg.common.exception.ResourceNotFoundException;
import com.studentpg.common.util.AadhaarUtils;
import com.studentpg.infrastructure.cloudinary.CloudinaryService;
import com.studentpg.modules.owner.entity.Owner;
import com.studentpg.modules.owner.entity.VerificationStatus;
import com.studentpg.modules.owner.repository.OwnerRepository;
import com.studentpg.modules.pg.entity.PG;
import com.studentpg.modules.pg.entity.PGImage;
import com.studentpg.modules.pg.entity.PropertyType;
import com.studentpg.modules.pg.entity.RoomPriceEntry;
import com.studentpg.modules.pg.repository.PGRepository;
import org.springframework.data.mongodb.core.geo.GeoJsonPoint;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.data.domain.Page;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.Instant;
import java.util.Objects;
import com.studentpg.modules.pg.entity.ApprovalStatus;
import com.studentpg.modules.pg.entity.Category;
import com.studentpg.modules.pg.entity.Gender;
import com.studentpg.modules.pg.entity.RoomType;


import lombok.RequiredArgsConstructor;
@Service
public class PGService {

    private final PGRepository pgRepository;
    private final OwnerRepository ownerRepository;
    private final CloudinaryService cloudinaryService;
    private final com.studentpg.modules.pg.repository.UnassignedImageUploadRepository unassignedImageUploadRepository;
    private final org.springframework.data.mongodb.core.MongoTemplate mongoTemplate;

    @org.springframework.beans.factory.annotation.Autowired
    public PGService(
            PGRepository pgRepository,
            OwnerRepository ownerRepository,
            CloudinaryService cloudinaryService,
            com.studentpg.modules.pg.repository.UnassignedImageUploadRepository unassignedImageUploadRepository,
            @org.springframework.beans.factory.annotation.Autowired(required = false)
            org.springframework.data.mongodb.core.MongoTemplate mongoTemplate
    ) {
        this.pgRepository = pgRepository;
        this.ownerRepository = ownerRepository;
        this.cloudinaryService = cloudinaryService;
        this.unassignedImageUploadRepository = unassignedImageUploadRepository;
        this.mongoTemplate = mongoTemplate;
    }

    public PGService(
            PGRepository pgRepository,
            OwnerRepository ownerRepository,
            CloudinaryService cloudinaryService,
            com.studentpg.modules.pg.repository.UnassignedImageUploadRepository unassignedImageUploadRepository
    ) {
        this(pgRepository, ownerRepository, cloudinaryService, unassignedImageUploadRepository, null);
    }

    public PGService(
            PGRepository pgRepository,
            OwnerRepository ownerRepository,
            CloudinaryService cloudinaryService
    ) {
        this(pgRepository, ownerRepository, cloudinaryService, null, null);
    }



    /*
     * ============================================================
     * AUTHENTICATED OWNER HELPER
     * ============================================================
     */

    private Owner getAuthenticatedOwner() {

        Authentication authentication =
                SecurityContextHolder
                        .getContext()
                        .getAuthentication();

        if (
    authentication == null
    || !authentication.isAuthenticated()
    || "anonymousUser".equals(authentication.getPrincipal())
    || authentication.getName() == null
    || authentication.getName().isBlank()
) {
            return null;
        }

        return ownerRepository
                .findByEmailIgnoreCase(
                        authentication.getName().trim()
                )
                .orElse(null);
    }


    /*
     * ============================================================
     * GET PG BY ID
     * ============================================================
     */

    public PG getPGById(String id) {
        return pgRepository
                .findById(id)
                .orElse(null);
    }


    /*
     * ============================================================
     * ADD PG
     * ============================================================
     */

    public String addPG(PG pg) {

        if (pg == null) {
            throw new IllegalArgumentException("PG data is required.");
        }

        Owner owner = getAuthenticatedOwner();

        if (owner == null) {
            throw new SecurityException("Authentication required.");
        }

        if (!owner.isActive()) {
            throw new SecurityException("Account is disabled.");
        }

        if (owner.getId() == null || owner.getId().isBlank()) {
            throw new SecurityException("Authenticated owner not found.");
        }
        /*
         * NEVER TRUST ownerId FROM FRONTEND
         */

        pg.setOwnerId(owner.getId());
        // Creation must never reuse a client-supplied Mongo document id or version.
        pg.setId(null);
        pg.setVersion(null);

        normalizeAndValidateLocation(pg);
        normalizeAndValidatePropertyAndPricing(pg);

        /*
         * MINIMUM 3 IMAGES
         */

        if (pg.getImages() == null || pg.getImages().size() < 3) {
            throw new IllegalArgumentException("At least 3 images are required.");
        }

        ClaimedImagesResult claimedResult =
                validateAndClaimPgImages(owner, pg.getImages(), java.util.List.of());
        java.util.List<com.studentpg.modules.pg.entity.UnassignedImageUpload> claimedUploads =
                claimedResult.claimedRecords();
        pg.setImages(claimedResult.trustedImages());

        try {
            applyWriteOnlyOnboardingFields(owner, pg);

            // Owners can never self-promote listings in V1
            pg.setFeatured(false);
            pg.setFeaturedUntil(null);

            /*
             * NEW PG ALWAYS REQUIRES APPROVAL
             */

            pg.setApprovalStatus(ApprovalStatus.PENDING);
            pg.setSubmittedAt(Instant.now());
        } catch (RuntimeException ex) {
            restoreClaimedUploadsIfUnreferenced(claimedUploads);
            throw ex;
        }

        try {
            pgRepository.save(pg);
        } catch (RuntimeException ex) {
            if (isDefinitelyRejectedPgSave(ex)) {
                restoreClaimedUploadsIfUnreferenced(claimedUploads);
            } else {
                org.slf4j.LoggerFactory.getLogger(PGService.class)
                        .warn("PG create save outcome is ambiguous; leaving {} claimed image upload record(s) absent for reconciliation ({})",
                                claimedUploads.size(), ex.getClass().getSimpleName());
            }
            throw ex;
        }

        return "PG added successfully. Waiting for admin approval.";
    }


    /*
     * ============================================================
     * GET OWNER PGs
     * ============================================================
     */

    public org.springframework.data.domain.Page<PG> getOwnerPGs(
            org.springframework.data.domain.Pageable pageable
    ) {

       Owner owner = getAuthenticatedOwner();

       if (owner == null) {
           throw new SecurityException("Authentication required.");
       }

       if (owner.getId() == null || owner.getId().isBlank()) {
           return Page.empty(pageable);
       }

       if (!owner.isActive()) {
           throw new SecurityException("Account is disabled.");
       }

        return pgRepository.findByOwnerId(
                owner.getId(),
                pageable
        );
    }


    /*
     * ============================================================
     * UPDATE PG
     *
     * IMPORTANT:
     *
     * OLD PG
     *    +
     * NEW PG
     *    ↓
     * COMPARE
     *
     * NO CHANGE
     *    ↓
     * STATUS UNCHANGED
     *
     * ACTUAL CHANGE
     *    ↓
     * STATUS = PENDING
     * ============================================================
     */

    @CacheEvict(
            value = {"approvedPgs", "pgDetails", "searchSuggestions", "pgSearch"},
            allEntries = true
    )
    public String updatePG(
            String id,
            PG updatedPG
    ) {

        if (updatedPG == null) {
            throw new IllegalArgumentException("PG data is required.");
        }


        /*
         * AUTHENTICATED OWNER
         */

        Owner owner = getAuthenticatedOwner();

        if (owner == null) {
    throw new SecurityException("Authentication required.");
}
if (!owner.isActive()) {
    throw new SecurityException("Account is disabled.");
}

        /*
         * FIND EXISTING PG
         */

        PG existingPG = pgRepository
                .findById(id)
                .orElse(null);

        if (existingPG == null) {
            throw new ResourceNotFoundException("PG not found.");
        }


        /*
         * OWNERSHIP CHECK
         */

        if (
                !owner.getId()
                        .equals(existingPG.getOwnerId())
        ) {
           throw new SecurityException("Access denied.");       
        }


        normalizeAndValidatePropertyAndPricing(updatedPG);

        /*
         * ========================================================
         * STEP 1
         * CHECK WHETHER ACTUAL CHANGE EXISTS
         * ========================================================
         */

        boolean changed =
                hasPGChanged(
                        existingPG,
                        updatedPG
                );


        /*
         * ========================================================
         * STEP 2
         * MINIMUM 3 IMAGES + OWNERSHIP / URL VALIDATION
         * ========================================================
         */

        if (
                updatedPG.getImages() == null
                        || updatedPG.getImages().size() < 3
        ) {
            throw new IllegalArgumentException("At least 3 images are required.");
        }

        if (!Objects.equals(updatedPG.getVersion(), existingPG.getVersion())) {
            if (updatedPG.getVersion() == null) {
                throw new com.studentpg.common.exception.ConflictException(
                        "Listing version is required. Please refresh the listing and try again.");
            }
            throw new com.studentpg.common.exception.ConflictException(
                    "This listing was updated by another request. Please refresh and try again.");
        }

        ClaimedImagesResult claimedResult =
                validateAndClaimPgImages(owner, updatedPG.getImages(), existingPG.getImages());
        java.util.List<com.studentpg.modules.pg.entity.UnassignedImageUpload> claimedUploads =
                claimedResult.claimedRecords();

        try {
            /*
             * ========================================================
             * STEP 3
             * UPDATE ONLY OWNER-EDITABLE FIELDS
             * ========================================================
             */

            existingPG.setPgName(
                    updatedPG.getPgName()
            );

            existingPG.setDescription(
                    updatedPG.getDescription()
            );

            existingPG.setGender(
                    updatedPG.getGender()
            );

            existingPG.setRoomType(
                    updatedPG.getRoomType()
            );

            existingPG.setCategory(
                    updatedPG.getCategory()
            );

            existingPG.setPropertyType(
                    updatedPG.getPropertyType()
            );

            existingPG.setRoomPricing(
                    updatedPG.getRoomPricing()
            );

            existingPG.setFoodAvailable(
                    updatedPG.isFoodAvailable()
            );

            existingPG.setWifiAvailable(
                    updatedPG.isWifiAvailable()
            );

            existingPG.setParkingAvailable(
                    updatedPG.isParkingAvailable()
            );

            existingPG.setLaundryAvailable(
                    updatedPG.isLaundryAvailable()
            );

            existingPG.setAcAvailable(
                    updatedPG.isAcAvailable()
            );

            existingPG.setPowerBackup(
                    updatedPG.isPowerBackup()
            );

            existingPG.setAddress(
                    updatedPG.getAddress()
            );

            existingPG.setCity(
                    updatedPG.getCity()
            );

            existingPG.setState(
                    updatedPG.getState()
            );

            existingPG.setPincode(
                    updatedPG.getPincode()
            );

            existingPG.setLandmark(
                    updatedPG.getLandmark()
            );

            normalizeAndValidateLocation(updatedPG);
            existingPG.setLocation(updatedPG.getLocation());

            existingPG.setRent(
                    updatedPG.getRent()
            );

            existingPG.setSecurityDeposit(
                    updatedPG.getSecurityDeposit()
            );

            existingPG.setNoticePeriod(
                    updatedPG.getNoticePeriod()
            );

            existingPG.setImages(
                    claimedResult.trustedImages()
            );

            if (changed) {
                existingPG.setApprovalStatus(ApprovalStatus.PENDING);
            }
        } catch (RuntimeException ex) {
            restoreClaimedUploadsIfUnreferenced(claimedUploads);
            throw ex;
        }

        try {
            pgRepository.save(existingPG);
        } catch (RuntimeException ex) {
            if (isDefinitelyRejectedPgSave(ex)) {
                restoreClaimedUploadsIfUnreferenced(claimedUploads);
            } else {
                org.slf4j.LoggerFactory.getLogger(PGService.class)
                        .warn("PG update save outcome is ambiguous for PG {}; leaving {} claimed image upload record(s) absent for reconciliation ({})",
                                id, claimedUploads.size(), ex.getClass().getSimpleName());
            }
            throw ex;
        }

        return changed
                ? "PG updated successfully. Waiting for admin approval."
                : "No changes detected. PG status remains unchanged.";
    }


    /*
     * ============================================================
     * CHANGE DETECTION
     * ============================================================
     */

    private void normalizeAndValidatePropertyAndPricing(PG pg) {
        if (pg.getPropertyType() == null) {
            pg.setPropertyType(PropertyType.PG);
        }

        java.util.List<RoomPriceEntry> entries = pg.getRoomPricing();
        if (entries != null && !entries.isEmpty()) {
            java.util.Set<RoomType> seen = new java.util.HashSet<>();
            java.math.BigDecimal minRent = null;
            for (RoomPriceEntry entry : entries) {
                if (entry == null || entry.getRoomType() == null) {
                    throw new IllegalArgumentException("Each room pricing entry must specify a valid room type.");
                }
                if (entry.getRent() == null || entry.getRent().compareTo(java.math.BigDecimal.ZERO) <= 0) {
                    throw new IllegalArgumentException("Room rent must be greater than zero.");
                }
                if (!seen.add(entry.getRoomType())) {
                    throw new IllegalArgumentException("Duplicate room type in roomPricing: " + entry.getRoomType());
                }
                if (minRent == null || entry.getRent().compareTo(minRent) < 0) {
                    minRent = entry.getRent();
                }
            }
            if (minRent != null) {
                pg.setRent(minRent);
            }
            if (pg.getRoomType() == null) {
                pg.setRoomType(entries.get(0).getRoomType());
            }
        } else if (pg.getRent() == null || pg.getRent().compareTo(java.math.BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("Rent or roomPricing must include at least one positive rent amount.");
        }
    }

    private void applyWriteOnlyOnboardingFields(Owner owner, PG pg) {
        String contactPhone = pg.getContactPhone();
        String confirmPhone = pg.getConfirmContactPhone();
        String aadhaar = pg.getAadhaarNumber();

        String cleanPhoneToPersist = null;
        String maskedAadhaarToPersist = null;

        if ((contactPhone != null && !contactPhone.isBlank()) || (confirmPhone != null && !confirmPhone.isBlank())) {
            String cleanPhone = contactPhone == null ? "" : contactPhone.replaceAll("\\D", "");
            String cleanConfirm = confirmPhone == null ? "" : confirmPhone.replaceAll("\\D", "");
            if (cleanPhone.length() == 12 && cleanPhone.startsWith("91")) {
                cleanPhone = cleanPhone.substring(2);
            }
            if (cleanConfirm.length() == 12 && cleanConfirm.startsWith("91")) {
                cleanConfirm = cleanConfirm.substring(2);
            }
            if (!cleanPhone.matches("^[6-9]\\d{9}$")) {
                throw new IllegalArgumentException("Please enter a valid 10-digit Indian mobile number.");
            }
            if (!cleanPhone.equals(cleanConfirm)) {
                throw new IllegalArgumentException("Contact number and confirm mobile number must match.");
            }
            cleanPhoneToPersist = cleanPhone;
        }

        if (aadhaar != null && !aadhaar.isBlank()) {
            if (!AadhaarUtils.isValid(aadhaar)) {
                throw new IllegalArgumentException("Aadhaar number must contain exactly 12 digits.");
            }
            if (owner.getVerificationStatus() != VerificationStatus.VERIFIED) {
                maskedAadhaarToPersist = AadhaarUtils.mask(aadhaar);
            }
        }

        if (cleanPhoneToPersist != null || maskedAadhaarToPersist != null) {
            if (mongoTemplate == null) {
                throw new IllegalStateException("Owner onboarding persistence is unavailable.");
            }
            if (cleanPhoneToPersist != null) {
                mongoTemplate.updateFirst(
                        org.springframework.data.mongodb.core.query.Query.query(
                                org.springframework.data.mongodb.core.query.Criteria.where("_id").is(owner.getId())),
                        new org.springframework.data.mongodb.core.query.Update().set("phone", cleanPhoneToPersist),
                        Owner.class
                );
                mongoTemplate.updateFirst(
                        org.springframework.data.mongodb.core.query.Query.query(
                                org.springframework.data.mongodb.core.query.Criteria.where("_id").is(owner.getId())
                                        .orOperator(
                                                org.springframework.data.mongodb.core.query.Criteria.where("whatsappNumber").is(null),
                                                org.springframework.data.mongodb.core.query.Criteria.where("whatsappNumber").is("")
                                        )),
                        new org.springframework.data.mongodb.core.query.Update().set("whatsappNumber", cleanPhoneToPersist),
                        Owner.class
                );
                owner.setPhone(cleanPhoneToPersist);
                if (owner.getWhatsappNumber() == null || owner.getWhatsappNumber().isBlank()) {
                    owner.setWhatsappNumber(cleanPhoneToPersist);
                }
            }
            if (maskedAadhaarToPersist != null) {
                // Guard against overwriting an owner who was concurrently verified by an admin.
                mongoTemplate.updateFirst(
                        org.springframework.data.mongodb.core.query.Query.query(
                                org.springframework.data.mongodb.core.query.Criteria.where("_id").is(owner.getId())
                                        .and("verificationStatus").ne(VerificationStatus.VERIFIED)),
                        new org.springframework.data.mongodb.core.query.Update()
                                .set("verificationDocumentType", "AADHAAR")
                                .set("verificationDocumentNumber", maskedAadhaarToPersist),
                        Owner.class
                );
                owner.setVerificationDocumentType("AADHAAR");
                owner.setVerificationDocumentNumber(maskedAadhaarToPersist);
            }
        }

        // Never leave write-only onboarding fields populated on the PG object
        pg.setContactPhone(null);
        pg.setConfirmContactPhone(null);
        pg.setAadhaarNumber(null);
    }

    private void normalizeAndValidateLocation(PG pg) {
        if (pg == null) {
            return;
        }

        if (pg.getLocation() != null) {
            validateCoordinates(pg.getLocation().getY(), pg.getLocation().getX());
            return;
        }

        Double latitude = pg.getLatitude();
        Double longitude = pg.getLongitude();

        if (latitude == null && longitude == null) {
            return;
        }

        if (latitude == null || longitude == null) {
            throw new IllegalArgumentException("Both latitude and longitude are required when providing a location.");
        }

        validateCoordinates(latitude, longitude);
        pg.setLocation(new GeoJsonPoint(longitude, latitude));
    }

    private void validateCoordinates(double latitude, double longitude) {
        if (Double.isNaN(latitude) || Double.isInfinite(latitude)
                || Double.isNaN(longitude) || Double.isInfinite(longitude)) {
            throw new IllegalArgumentException("Latitude and longitude must be valid numbers.");
        }

        if (latitude < -90 || latitude > 90) {
            throw new IllegalArgumentException("Latitude must be between -90 and 90.");
        }

        if (longitude < -180 || longitude > 180) {
            throw new IllegalArgumentException("Longitude must be between -180 and 180.");
        }
    }

    private boolean hasPGChanged(
            PG oldPG,
            PG newPG
    ) {


        /*
         * BASIC DETAILS
         */

        if (
                !Objects.equals(
                        oldPG.getPgName(),
                        newPG.getPgName()
                )
        ) {
            return true;
        }


        if (
                !Objects.equals(
                        oldPG.getDescription(),
                        newPG.getDescription()
                )
        ) {
            return true;
        }


        if (
                !Objects.equals(
                        oldPG.getGender(),
                        newPG.getGender()
                )
        ) {
            return true;
        }


        if (
                !Objects.equals(
                        oldPG.getRoomType(),
                        newPG.getRoomType()
                )
        ) {
            return true;
        }


        if (
                !Objects.equals(
                        oldPG.getCategory(),
                        newPG.getCategory()
                )
        ) {
            return true;
        }

        if (
                !Objects.equals(
                        oldPG.getPropertyType() == null ? PropertyType.PG : oldPG.getPropertyType(),
                        newPG.getPropertyType() == null ? PropertyType.PG : newPG.getPropertyType()
                )
        ) {
            return true;
        }

        if (
                !Objects.equals(
                        oldPG.getRoomPricing() == null ? java.util.List.of() : oldPG.getRoomPricing(),
                        newPG.getRoomPricing() == null ? java.util.List.of() : newPG.getRoomPricing()
                )
        ) {
            return true;
        }


        /*
         * AMENITIES
         */

        if (
                oldPG.isFoodAvailable()
                        != newPG.isFoodAvailable()
        ) {
            return true;
        }


        if (
                oldPG.isWifiAvailable()
                        != newPG.isWifiAvailable()
        ) {
            return true;
        }


        if (
                oldPG.isParkingAvailable()
                        != newPG.isParkingAvailable()
        ) {
            return true;
        }


        if (
                oldPG.isLaundryAvailable()
                        != newPG.isLaundryAvailable()
        ) {
            return true;
        }


        if (
                oldPG.isAcAvailable()
                        != newPG.isAcAvailable()
        ) {
            return true;
        }


        if (
                oldPG.isPowerBackup()
                        != newPG.isPowerBackup()
        ) {
            return true;
        }


        /*
         * LOCATION
         */

        if (
                !Objects.equals(
                        oldPG.getAddress(),
                        newPG.getAddress()
                )
        ) {
            return true;
        }


        if (
                !Objects.equals(
                        oldPG.getCity(),
                        newPG.getCity()
                )
        ) {
            return true;
        }


        if (
                !Objects.equals(
                        oldPG.getState(),
                        newPG.getState()
                )
        ) {
            return true;
        }


        if (
                !Objects.equals(
                        oldPG.getPincode(),
                        newPG.getPincode()
                )
        ) {
            return true;
        }


        if (
                !Objects.equals(
                        oldPG.getLandmark(),
                        newPG.getLandmark()
                )
        ) {
            return true;
        }

        if (!Objects.equals(oldPG.getLocation(), newPG.getLocation())) {
            return true;
        }

        /*
         * PRICING
         */

        if (
                !Objects.equals(
                        oldPG.getRent(),
                        newPG.getRent()
                )
        ) {
            return true;
        }


        if (
                !Objects.equals(
                        oldPG.getSecurityDeposit(),
                        newPG.getSecurityDeposit()
                )
        ) {
            return true;
        }


        if (
                !Objects.equals(
                        oldPG.getNoticePeriod(),
                        newPG.getNoticePeriod()
                )
        ) {
            return true;
        }


        /*
         * IMAGES
         */

        if (
                !Objects.equals(
                        oldPG.getImages(),
                        newPG.getImages()
                )
        ) {
            return true;
        }


        /*
         * NOTHING CHANGED
         */

        return false;
    }


    /*
     * ============================================================
     * DELETE PG
     * ============================================================
     */

    @CacheEvict(
            value = {"approvedPgs", "pgDetails", "searchSuggestions", "pgSearch"},
            allEntries = true
    )
    public String deletePG(String id) {

        Owner owner = getAuthenticatedOwner();

        if (owner == null) {
    throw new SecurityException("Authentication required.");
}
if (!owner.isActive()) {
    throw new SecurityException("Account is disabled.");
}
        PG existingPG = pgRepository
                .findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("PG not found."));

        if (!owner.getId().equals(existingPG.getOwnerId())) {
            throw new SecurityException("Access denied.");
        }

        // Optimistic-lock guarded delete prevents races with concurrent edits, image changes, or moderation.
        pgRepository.delete(existingPG);

        if (cloudinaryService != null && unassignedImageUploadRepository != null && existingPG.getImages() != null) {
            for (PGImage img : existingPG.getImages()) {
                if (img != null && isSafePgAssetPublicId(img.getPublicId())) {
                    try {
                        if (!pgRepository.existsByImagesPublicId(img.getPublicId())
                                && unassignedImageUploadRepository.findByPublicId(img.getPublicId()).isEmpty()) {
                            cloudinaryService.deleteImage(img.getPublicId());
                        }
                    } catch (Exception ex) {
                        org.slf4j.LoggerFactory.getLogger(PGService.class)
                                .warn("Failed to delete Cloudinary image for PG {} ({})",
                                        id, ex.getClass().getSimpleName());
                    }
                }
            }
        }

        return "PG deleted successfully.";
    }


    /*
     * ============================================================
     * UPLOAD SINGLE IMAGE
     * ============================================================
     */

    public PGImage uploadSingleImage(MultipartFile image) throws IOException {
        Owner owner = getAuthenticatedOwner();
        if (owner == null) {
            throw new SecurityException("Authentication required.");
        }
        if (!owner.isActive()) {
            throw new SecurityException("Account is disabled.");
        }
        if (!com.studentpg.common.util.ImageValidator.isValidImage(image)) {
            throw new IllegalArgumentException("Invalid image file. Only valid JPEG, PNG, WebP, and GIF images up to 5MB are allowed.");
        }
        if (unassignedImageUploadRepository == null) {
            throw new org.springframework.security.access.AccessDeniedException("Image ownership tracking is unavailable.");
        }
        CloudinaryService.UploadedPgImage uploadedMeta = cloudinaryService.uploadImageWithMetadata(image);
        String cloudName = cloudinaryService != null ? cloudinaryService.getCloudName() : null;
        if (!isValidUploadedPgImageMetadata(uploadedMeta, cloudName)) {
            throw new IllegalStateException("Uploaded image metadata is invalid.");
        }
        PGImage uploaded = new PGImage(uploadedMeta.publicId(), uploadedMeta.url());
        try {
            unassignedImageUploadRepository.save(new com.studentpg.modules.pg.entity.UnassignedImageUpload(
                    uploadedMeta.publicId(),
                    owner.getId(),
                    Instant.now(),
                    uploadedMeta.url(),
                    uploadedMeta.format(),
                    uploadedMeta.resourceType()));
        } catch (RuntimeException ex) {
            if (isDefinitelyNotCommittedUnassignedSave(ex)) {
                safeCleanupUploadedPgImage(uploadedMeta.publicId());
            } else {
                org.slf4j.LoggerFactory.getLogger(PGService.class)
                        .warn("Unassigned upload persistence outcome is ambiguous; preserving Cloudinary asset for reconciliation ({})",
                                ex.getClass().getSimpleName());
            }
            throw ex;
        }
        return uploaded;
    }

    public String deleteUnassignedImage(String publicId) throws IOException {
        Owner owner = getAuthenticatedOwner();
        if (owner == null) {
            throw new SecurityException("Authentication required.");
        }
        if (!owner.isActive()) {
            throw new SecurityException("Account is disabled.");
        }
        if (!isSafePgAssetPublicId(publicId)) {
            throw new IllegalArgumentException("Invalid image public ID.");
        }
        if (unassignedImageUploadRepository == null) {
            throw new org.springframework.security.access.AccessDeniedException("You do not have permission to delete this unassigned image.");
        }
        try {
            if (pgRepository.existsByImagesPublicId(publicId)) {
                throw new IllegalStateException("Cannot delete an image that is assigned to an existing PG listing.");
            }
        } catch (IllegalStateException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            throw new org.springframework.security.access.AccessDeniedException("Unable to verify ownership of this unassigned image.");
        }

        com.studentpg.modules.pg.entity.UnassignedImageUpload uploadRecord;
        try {
            uploadRecord = unassignedImageUploadRepository.findByPublicId(publicId).orElse(null);
            if (uploadRecord == null || !owner.getId().equals(uploadRecord.getOwnerId())) {
                throw new org.springframework.security.access.AccessDeniedException("You do not have permission to delete this unassigned image.");
            }
            // Atomic claim prevents concurrent delete/attach races on the same upload record.
            long deleted = unassignedImageUploadRepository.deleteByPublicIdAndOwnerId(publicId, owner.getId());
            if (deleted != 1) {
                throw new org.springframework.security.access.AccessDeniedException("You do not have permission to delete this unassigned image.");
            }
        } catch (org.springframework.security.access.AccessDeniedException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            throw new org.springframework.security.access.AccessDeniedException("Unable to verify ownership of this unassigned image.");
        }

        try {
            cloudinaryService.deleteImage(publicId);
        } catch (IOException | RuntimeException ex) {
            try {
                if (!pgRepository.existsByImagesPublicId(publicId)) {
                    unassignedImageUploadRepository.save(uploadRecord);
                }
            } catch (Exception restoreEx) {
                org.slf4j.LoggerFactory.getLogger(PGService.class)
                        .warn("Skipping unassigned upload record restore after delete failure ({})", restoreEx.getClass().getSimpleName());
            }
            throw ex;
        }
        return "Image cleaned up successfully.";
    }

    private static final java.util.regex.Pattern SAFE_PG_PUBLIC_ID_PATTERN =
            java.util.regex.Pattern.compile("^studentpg/[A-Za-z0-9_-]{1,180}$");
    private static final java.util.Set<String> RESERVED_PG_ROOT_SEGMENTS =
            java.util.Set.of("owners", "owner-verifications", "issue-reports");

    public static boolean isSafePgAssetPublicId(String publicId) {
        if (publicId == null || publicId.isBlank() || publicId.length() > 200) {
            return false;
        }
        if (!SAFE_PG_PUBLIC_ID_PATTERN.matcher(publicId).matches()) {
            return false;
        }
        String segmentLower = publicId.substring("studentpg/".length()).toLowerCase(java.util.Locale.ROOT);
        return !RESERVED_PG_ROOT_SEGMENTS.contains(segmentLower);
    }

    private static final java.util.Set<String> SUPPORTED_PG_IMAGE_FORMATS =
            java.util.Set.of("jpg", "jpeg", "png", "webp", "gif");

    private record ClaimedImagesResult(
            java.util.List<com.studentpg.modules.pg.entity.UnassignedImageUpload> claimedRecords,
            java.util.List<PGImage> trustedImages
    ) {}

    public static boolean isValidPgImageUrl(String publicId, String url, String cloudName) {
        return isValidPgImageUrlInternal(publicId, url, null, cloudName);
    }

    public static boolean isValidPgImageUrlForFormat(String publicId, String url, String format, String cloudName) {
        if (format == null || format.isBlank()) {
            return false;
        }
        String normalizedFormat = format.trim().toLowerCase(java.util.Locale.ROOT);
        if (!SUPPORTED_PG_IMAGE_FORMATS.contains(normalizedFormat)) {
            return false;
        }
        return isValidPgImageUrlInternal(publicId, url, normalizedFormat, cloudName);
    }

    private static boolean isValidPgImageUrlInternal(String publicId, String url, String exactFormat, String cloudName) {
        if (!isSafePgAssetPublicId(publicId) || url == null || url.isBlank()
                || cloudName == null || cloudName.isBlank()) {
            return false;
        }
        if (!url.equals(url.trim()) || url.chars().anyMatch(c -> c <= 0x1F || c == 0x7F || Character.isWhitespace(c))) {
            return false;
        }
        String expectedPrefix = "https://res.cloudinary.com/" + cloudName.trim() + "/image/upload/";
        if (!url.startsWith(expectedPrefix)) {
            return false;
        }
        String remainder = url.substring(expectedPrefix.length());
        if (remainder.contains("?") || remainder.contains("#") || remainder.contains("..")
                || remainder.contains("\\") || remainder.contains("%")) {
            return false;
        }
        if (remainder.startsWith("v")) {
            int slashIdx = remainder.indexOf('/');
            if (slashIdx > 1 && remainder.substring(1, slashIdx).chars().allMatch(Character::isDigit)) {
                remainder = remainder.substring(slashIdx + 1);
            }
        }
        if (exactFormat == null && remainder.equals(publicId)) {
            return true;
        }
        if (remainder.startsWith(publicId + ".")) {
            String ext = remainder.substring(publicId.length() + 1).toLowerCase(java.util.Locale.ROOT);
            return exactFormat != null
                    ? exactFormat.equals(ext)
                    : SUPPORTED_PG_IMAGE_FORMATS.contains(ext);
        }
        return false;
    }

    public static boolean isValidUploadedPgImageMetadata(CloudinaryService.UploadedPgImage metadata, String cloudName) {
        if (metadata == null) {
            return false;
        }
        if (!"image".equals(metadata.resourceType())) {
            return false;
        }
        return isSafePgAssetPublicId(metadata.publicId())
                && isValidPgImageUrlForFormat(metadata.publicId(), metadata.url(), metadata.format(), cloudName);
    }

    private ClaimedImagesResult validateAndClaimPgImages(
            Owner owner,
            java.util.List<PGImage> submittedImages,
            java.util.List<PGImage> existingImages
    ) {
        java.util.Map<String, PGImage> existingByPublicId = new java.util.HashMap<>();
        if (existingImages != null) {
            for (PGImage existing : existingImages) {
                if (existing != null && existing.getPublicId() != null && !existing.getPublicId().isBlank()) {
                    existingByPublicId.put(existing.getPublicId(), existing);
                }
            }
        }

        java.util.Set<String> seenPublicIds = new java.util.HashSet<>();
        java.util.List<PGImage> toClaim = new java.util.ArrayList<>();
        String cloudName = cloudinaryService != null ? cloudinaryService.getCloudName() : null;

        // Pass 1: validate all entries (nulls, duplicates, unchanged legacy, prefix, URL match) BEFORE touching ownership records.
        for (PGImage img : submittedImages) {
            if (img == null || img.getPublicId() == null || img.getPublicId().isBlank()
                    || img.getUrl() == null || img.getUrl().isBlank()) {
                throw new IllegalArgumentException("Invalid image entry.");
            }
            String publicId = img.getPublicId();
            if (!seenPublicIds.add(publicId)) {
                throw new IllegalArgumentException("Duplicate image public IDs are not allowed.");
            }

            // Legacy/existing unchanged entries on updatePG are allowed verbatim without re-claiming.
            PGImage existing = existingByPublicId.get(publicId);
            if (existing != null) {
                if (!Objects.equals(existing.getUrl(), img.getUrl())) {
                    throw new org.springframework.security.access.AccessDeniedException("Modifying existing image URLs is not allowed.");
                }
                continue;
            }

            if (!isSafePgAssetPublicId(publicId) || !isValidPgImageUrl(publicId, img.getUrl(), cloudName)) {
                throw new IllegalArgumentException("Invalid image URL or public ID.");
            }
            toClaim.add(img);
        }

        // Pass 2: validate authoritative upload metadata and atomically claim all newly attached uploads.
        java.util.List<com.studentpg.modules.pg.entity.UnassignedImageUpload> claimed = new java.util.ArrayList<>();
        java.util.Map<String, PGImage> trustedByPublicId = new java.util.HashMap<>();
        try {
            for (PGImage img : toClaim) {
                String publicId = img.getPublicId();
                if (unassignedImageUploadRepository == null) {
                    throw new org.springframework.security.access.AccessDeniedException("You do not have permission to attach this image.");
                }
                if (pgRepository.existsByImagesPublicId(publicId)) {
                    throw new com.studentpg.common.exception.ConflictException("Image is already assigned to another PG listing.");
                }

                com.studentpg.modules.pg.entity.UnassignedImageUpload record;
                try {
                    record = unassignedImageUploadRepository.findByPublicId(publicId).orElse(null);
                    if (record == null || !owner.getId().equals(record.getOwnerId())) {
                        throw new org.springframework.security.access.AccessDeniedException("You do not have permission to attach this image.");
                    }
                    // Legacy unassigned records without authoritative metadata fail closed; never trust client URL.
                    if (record.getUrl() == null || record.getUrl().isBlank()
                            || record.getFormat() == null || record.getFormat().isBlank()
                            || record.getResourceType() == null || record.getResourceType().isBlank()) {
                        throw new IllegalStateException(
                                "This uploaded image is missing verification metadata. Please remove it and upload the image again.");
                    }
                    String storedResourceType = record.getResourceType().trim().toLowerCase(java.util.Locale.ROOT);
                    String storedFormat = record.getFormat().trim().toLowerCase(java.util.Locale.ROOT);
                    if (!"image".equals(storedResourceType)
                            || !isSafePgAssetPublicId(record.getPublicId())
                            || !isValidPgImageUrlForFormat(record.getPublicId(), record.getUrl(), storedFormat, cloudName)) {
                        throw new IllegalArgumentException("Uploaded image metadata is invalid or unsupported.");
                    }
                    if (!Objects.equals(record.getPublicId(), img.getPublicId())
                            || !Objects.equals(record.getUrl(), img.getUrl())) {
                        throw new IllegalArgumentException("Submitted image URL does not match the uploaded image.");
                    }

                    long deleted = unassignedImageUploadRepository.deleteByPublicIdAndOwnerId(publicId, owner.getId());
                    if (deleted != 1) {
                        throw new org.springframework.security.access.AccessDeniedException("You do not have permission to attach this image.");
                    }
                } catch (org.springframework.security.access.AccessDeniedException
                        | IllegalArgumentException
                        | IllegalStateException ex) {
                    throw ex;
                } catch (RuntimeException ex) {
                    throw new org.springframework.security.access.AccessDeniedException("Unable to verify image ownership.");
                }
                claimed.add(record);
                trustedByPublicId.put(record.getPublicId(), new PGImage(record.getPublicId(), record.getUrl()));
            }

            java.util.List<PGImage> trustedImages = new java.util.ArrayList<>(submittedImages.size());
            for (PGImage img : submittedImages) {
                PGImage existing = existingByPublicId.get(img.getPublicId());
                if (existing != null) {
                    trustedImages.add(new PGImage(existing.getPublicId(), existing.getUrl()));
                } else {
                    trustedImages.add(trustedByPublicId.get(img.getPublicId()));
                }
            }
            return new ClaimedImagesResult(claimed, trustedImages);
        } catch (RuntimeException ex) {
            restoreClaimedUploadsIfUnreferenced(claimed);
            throw ex;
        }
    }

    private boolean isDefinitelyRejectedPgSave(RuntimeException ex) {
        return ex instanceof IllegalArgumentException
                || ex instanceof jakarta.validation.ConstraintViolationException
                || ex instanceof org.springframework.dao.DuplicateKeyException
                || ex instanceof org.springframework.dao.OptimisticLockingFailureException;
    }

    private boolean isDefinitelyNotCommittedUnassignedSave(RuntimeException ex) {
        return ex instanceof IllegalArgumentException
                || ex instanceof jakarta.validation.ConstraintViolationException;
    }

    private void restoreClaimedUploadsIfUnreferenced(java.util.List<com.studentpg.modules.pg.entity.UnassignedImageUpload> claimed) {
        if (unassignedImageUploadRepository == null || claimed == null || claimed.isEmpty()) {
            return;
        }
        for (com.studentpg.modules.pg.entity.UnassignedImageUpload record : claimed) {
            try {
                // Fail closed: never restore an ownership record if the image is attached or reference state is unknown.
                if (pgRepository.existsByImagesPublicId(record.getPublicId())) {
                    continue;
                }
                unassignedImageUploadRepository.save(record);
            } catch (Exception ex) {
                org.slf4j.LoggerFactory.getLogger(PGService.class)
                        .warn("Skipping restore of claimed image ownership record ({})", ex.getClass().getSimpleName());
            }
        }
    }

    private void safeCleanupUploadedPgImage(String publicId) {
        if (cloudinaryService == null || unassignedImageUploadRepository == null || !isSafePgAssetPublicId(publicId)) {
            return;
        }
        try {
            if (!pgRepository.existsByImagesPublicId(publicId)
                    && unassignedImageUploadRepository.findByPublicId(publicId).isEmpty()) {
                cloudinaryService.deleteImage(publicId);
            }
        } catch (Exception ex) {
            org.slf4j.LoggerFactory.getLogger(PGService.class)
                    .warn("Skipping Cloudinary cleanup because reference state could not be verified ({})",
                            ex.getClass().getSimpleName());
        }
    }

    /*
     * ============================================================
     * UPLOAD IMAGES
     * ============================================================
     */

    public String uploadImages(
            String pgId,
            MultipartFile[] images
    ) throws IOException {

        Owner owner = getAuthenticatedOwner();
        if (owner == null) {
            throw new SecurityException("Authentication required.");
        }
        if (!owner.isActive()) {
            throw new SecurityException("Account is disabled.");
        }
        if (images == null || images.length == 0) {
            throw new IllegalArgumentException("At least one image is required.");
        }

        PG pg = pgRepository.findById(pgId).orElse(null);
        if (pg == null) {
            throw new ResourceNotFoundException("PG not found.");
        }
        if (!owner.getId().equals(pg.getOwnerId())) {
            throw new SecurityException("Access denied.");
        }
        if (pg.getImages() == null) {
            throw new IllegalStateException("PG image collection is not initialized.");
        }
        if (pg.getImages().size() + images.length > 10) {
            throw new IllegalArgumentException("A PG can have a maximum of 10 images.");
        }

        // Validate ALL files before uploading any asset.
        for (MultipartFile image : images) {
            if (!com.studentpg.common.util.ImageValidator.isValidImage(image)) {
                throw new IllegalArgumentException("Invalid image file. Only valid JPEG, PNG, WebP, and GIF images up to 5MB are allowed.");
            }
        }

        java.util.List<PGImage> newlyUploaded = new java.util.ArrayList<>();
        String cloudName = cloudinaryService != null ? cloudinaryService.getCloudName() : null;
        try {
            for (MultipartFile image : images) {
                CloudinaryService.UploadedPgImage meta = cloudinaryService.uploadImageWithMetadata(image);
                if (!isValidUploadedPgImageMetadata(meta, cloudName)) {
                    throw new IllegalStateException("Uploaded image metadata is invalid.");
                }
                newlyUploaded.add(new PGImage(meta.publicId(), meta.url()));
            }
            java.util.List<PGImage> combined = new java.util.ArrayList<>(pg.getImages());
            combined.addAll(newlyUploaded);
            pg.setImages(combined);
        } catch (IOException | RuntimeException ex) {
            for (PGImage uploaded : newlyUploaded) {
                if (uploaded != null) {
                    safeCleanupUploadedPgImage(uploaded.getPublicId());
                }
            }
            throw ex;
        }

        try {
            pgRepository.save(pg);
        } catch (RuntimeException ex) {
            if (isDefinitelyRejectedPgSave(ex)) {
                for (PGImage uploaded : newlyUploaded) {
                    if (uploaded != null) {
                        safeCleanupUploadedPgImage(uploaded.getPublicId());
                    }
                }
            } else {
                org.slf4j.LoggerFactory.getLogger(PGService.class)
                        .warn("PG uploadImages save outcome is ambiguous for PG {}; preserving {} uploaded image(s) for reconciliation ({})",
                                pgId, newlyUploaded.size(), ex.getClass().getSimpleName());
            }
            throw ex;
        }

        return "Images uploaded successfully.";
    }


    /*
     * ============================================================
     * DELETE IMAGE
     * ============================================================
     */

    public String deleteImage(
            String pgId,
            String publicId
    ) throws IOException {

        Owner owner = getAuthenticatedOwner();
        if (owner == null) {
            throw new SecurityException("Authentication required.");
        }
        if (!owner.isActive()) {
            throw new SecurityException("Account is disabled.");
        }
        PG pg = pgRepository.findById(pgId).orElse(null);
        if (pg == null) {
            throw new ResourceNotFoundException("PG not found.");
        }
        if (!owner.getId().equals(pg.getOwnerId())) {
            throw new SecurityException("Access denied.");
        }
        if (pg.getImages() == null || pg.getImages().isEmpty()) {
            throw new ResourceNotFoundException("No images found.");
        }

        PGImage imageToDelete = pg.getImages().stream()
                .filter(image -> image != null && Objects.equals(image.getPublicId(), publicId))
                .findFirst()
                .orElse(null);
        if (imageToDelete == null) {
            throw new ResourceNotFoundException("Image not found.");
        }

        // Remove from DB FIRST so assets still referenced elsewhere are never deleted.
        java.util.List<PGImage> remaining = new java.util.ArrayList<>(pg.getImages());
        remaining.removeIf(image -> image != null && Objects.equals(image.getPublicId(), publicId));
        pg.setImages(remaining);
        pgRepository.save(pg);

        if (cloudinaryService != null && unassignedImageUploadRepository != null && isSafePgAssetPublicId(imageToDelete.getPublicId())) {
            try {
                if (!pgRepository.existsByImagesPublicId(imageToDelete.getPublicId())
                        && unassignedImageUploadRepository.findByPublicId(imageToDelete.getPublicId()).isEmpty()) {
                    cloudinaryService.deleteImage(imageToDelete.getPublicId());
                }
            } catch (Exception ex) {
                org.slf4j.LoggerFactory.getLogger(PGService.class)
                        .warn("Failed to delete Cloudinary image after DB removal for PG {} ({})",
                                pgId, ex.getClass().getSimpleName());
            }
        }

        return "Image deleted successfully.";
    }


    /*
     * ============================================================
     * GET PG FOR OWNER
     * ============================================================
     */

    public PG getPGByIdForOwner(
            String id
    ) {

        Owner owner = getAuthenticatedOwner();

        if (owner == null) {
            throw new SecurityException(
        "Authentication required."
);
        }


        PG pg = pgRepository
        .findById(id)
        .orElseThrow(
                () ->
                        new ResourceNotFoundException(
                                "PG not found."
                        )
        );


        if (
                !owner.getId()
                        .equals(pg.getOwnerId())
        ) {
            throw new SecurityException(
        "Access denied."
                );
        }


        return pg;
    }


    /*
     * ============================================================
     * REPLACE IMAGE
     * ============================================================
     */

    public String replaceImage(
            String pgId,
            String publicId,
            MultipartFile newImage
    ) throws IOException {

        Owner owner = getAuthenticatedOwner();
        if (owner == null) {
            throw new SecurityException("Authentication required.");
        }
        if (!owner.isActive()) {
            throw new SecurityException("Account is disabled.");
        }

        PG pg = pgRepository.findById(pgId).orElse(null);
        if (pg == null) {
            throw new ResourceNotFoundException("PG not found.");
        }
        if (!owner.getId().equals(pg.getOwnerId())) {
            throw new SecurityException("Access denied.");
        }
        if (pg.getImages() == null || pg.getImages().isEmpty()) {
            throw new ResourceNotFoundException("Image not found.");
        }

        PGImage existingImage = pg.getImages().stream()
                .filter(image -> image != null && Objects.equals(image.getPublicId(), publicId))
                .findFirst()
                .orElse(null);
        if (existingImage == null) {
            throw new ResourceNotFoundException("Image not found.");
        }
        if (!com.studentpg.common.util.ImageValidator.isValidImage(newImage)) {
            throw new IllegalArgumentException("Invalid image file. Only valid JPEG, PNG, WebP, and GIF images up to 5MB are allowed.");
        }

        String cloudName = cloudinaryService != null ? cloudinaryService.getCloudName() : null;
        CloudinaryService.UploadedPgImage uploadedMeta = cloudinaryService.uploadImageWithMetadata(newImage);
        if (!isValidUploadedPgImageMetadata(uploadedMeta, cloudName)) {
            throw new IllegalStateException("Uploaded image metadata is invalid.");
        }
        PGImage uploadedImage = new PGImage(uploadedMeta.publicId(), uploadedMeta.url());
        try {
            java.util.List<PGImage> updated = new java.util.ArrayList<>(pg.getImages());
            int imageIndex = updated.indexOf(existingImage);
            updated.set(imageIndex, uploadedImage);
            pg.setImages(updated);
        } catch (RuntimeException ex) {
            if (uploadedImage != null) {
                safeCleanupUploadedPgImage(uploadedImage.getPublicId());
            }
            throw ex;
        }

        try {
            pgRepository.save(pg);
        } catch (RuntimeException ex) {
            if (isDefinitelyRejectedPgSave(ex) && uploadedImage != null) {
                safeCleanupUploadedPgImage(uploadedImage.getPublicId());
            } else {
                org.slf4j.LoggerFactory.getLogger(PGService.class)
                        .warn("PG replaceImage save outcome is ambiguous for PG {}; preserving uploaded asset for reconciliation ({})",
                                pgId, ex.getClass().getSimpleName());
            }
            throw ex;
        }

        // Delete old image ONLY after DB save and only if no other listing or upload record references it.
        if (cloudinaryService != null && unassignedImageUploadRepository != null && isSafePgAssetPublicId(existingImage.getPublicId())) {
            try {
                if (!pgRepository.existsByImagesPublicId(existingImage.getPublicId())
                        && unassignedImageUploadRepository.findByPublicId(existingImage.getPublicId()).isEmpty()) {
                    cloudinaryService.deleteImage(existingImage.getPublicId());
                }
            } catch (Exception ex) {
                org.slf4j.LoggerFactory.getLogger(PGService.class)
                        .warn("Failed to delete replaced Cloudinary image for PG {} ({})",
                                pgId, ex.getClass().getSimpleName());
            }
        }

        return "Image replaced successfully.";
    }
}