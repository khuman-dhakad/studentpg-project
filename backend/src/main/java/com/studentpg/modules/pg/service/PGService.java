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

    @org.springframework.beans.factory.annotation.Autowired
    public PGService(
            PGRepository pgRepository,
            OwnerRepository ownerRepository,
            CloudinaryService cloudinaryService,
            com.studentpg.modules.pg.repository.UnassignedImageUploadRepository unassignedImageUploadRepository
    ) {
        this.pgRepository = pgRepository;
        this.ownerRepository = ownerRepository;
        this.cloudinaryService = cloudinaryService;
        this.unassignedImageUploadRepository = unassignedImageUploadRepository;
    }

    public PGService(
            PGRepository pgRepository,
            OwnerRepository ownerRepository,
            CloudinaryService cloudinaryService
    ) {
        this(pgRepository, ownerRepository, cloudinaryService, null);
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
        // Creation must never reuse a client-supplied Mongo document id.
        pg.setId(null);

        normalizeAndValidateLocation(pg);
        normalizeAndValidatePropertyAndPricing(pg);
        applyWriteOnlyOnboardingFields(owner, pg);

        // Owners can never self-promote listings in V1
        pg.setFeatured(false);
        pg.setFeaturedUntil(null);

        /*
         * NEW PG ALWAYS REQUIRES APPROVAL
         */

        pg.setApprovalStatus(
ApprovalStatus.PENDING
);
        pg.setSubmittedAt(Instant.now());



        /*
         * MINIMUM 3 IMAGES
         */

        if (pg.getImages() == null || pg.getImages().size() < 3
        ) {
            throw new IllegalArgumentException("At least 3 images are required.");
        }


        pgRepository.save(pg);

        if (unassignedImageUploadRepository != null && pg.getImages() != null) {
            for (PGImage img : pg.getImages()) {
                if (img != null && img.getPublicId() != null) {
                    unassignedImageUploadRepository.deleteByPublicId(img.getPublicId());
                }
            }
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
         * MINIMUM 3 IMAGES
         * ========================================================
         */

        if (
                updatedPG.getImages() == null
                        || updatedPG.getImages().size() < 3
        ) {
            throw new IllegalArgumentException("At least 3 images are required.");
        }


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


        /*
         * ========================================================
         * AMENITIES
         * ========================================================
         */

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


        /*
         * ========================================================
         * LOCATION
         * ========================================================
         */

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

        /*
         * ========================================================
         * PRICING
         * ========================================================
         */

        existingPG.setRent(
                updatedPG.getRent()
        );

        existingPG.setSecurityDeposit(
                updatedPG.getSecurityDeposit()
        );

        existingPG.setNoticePeriod(
                updatedPG.getNoticePeriod()
        );


        /*
         * ========================================================
         * IMAGES
         * ========================================================
         */

        existingPG.setImages(
                updatedPG.getImages()
        );


        /*
         * ========================================================
         * STATUS DECISION
         * ========================================================
         *
         * changed = false
         *     → KEEP OLD STATUS
         *
         * changed = true
         *     → PENDING
         * ========================================================
         */

        if (changed) {

            existingPG.setApprovalStatus(ApprovalStatus.PENDING);
            pgRepository.save(existingPG);

            return "PG updated successfully. Waiting for admin approval.";
        }


        /*
         * NO CHANGE
         *
         * IMPORTANT:
         * approvalStatus is NOT modified.
         */

        pgRepository.save(existingPG);

        return "No changes detected. PG status remains unchanged.";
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

        boolean ownerModified = false;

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
            owner.setPhone(cleanPhone);
            if (owner.getWhatsappNumber() == null || owner.getWhatsappNumber().isBlank()) {
                owner.setWhatsappNumber(cleanPhone);
            }
            ownerModified = true;
        }

        if (aadhaar != null && !aadhaar.isBlank()) {
            if (!AadhaarUtils.isValid(aadhaar)) {
                throw new IllegalArgumentException("Aadhaar number must contain exactly 12 digits.");
            }
            if (owner.getVerificationStatus() != VerificationStatus.VERIFIED) {
                owner.setVerificationDocumentType("AADHAAR");
                owner.setVerificationDocumentNumber(AadhaarUtils.mask(aadhaar));
                ownerModified = true;
            }
        }

        if (ownerModified) {
            ownerRepository.save(owner);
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

        if (cloudinaryService != null && existingPG.getImages() != null) {
            for (PGImage img : existingPG.getImages()) {
                if (img != null && img.getPublicId() != null && !img.getPublicId().isBlank()) {
                    try {
                        cloudinaryService.deleteImage(img.getPublicId());
                    } catch (Exception ex) {
                        org.slf4j.LoggerFactory.getLogger(PGService.class)
                                .warn("Failed to delete Cloudinary image {} for PG {}: {}",
                                        img.getPublicId(), id, ex.getMessage());
                    }
                }
            }
        }

        pgRepository.deleteByIdAndOwnerId(
                id,
                owner.getId()
        );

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
        PGImage uploaded = cloudinaryService.uploadImage(image);
        if (unassignedImageUploadRepository != null && uploaded != null && uploaded.getPublicId() != null) {
            unassignedImageUploadRepository.save(new com.studentpg.modules.pg.entity.UnassignedImageUpload(
                    uploaded.getPublicId(), owner.getId(), Instant.now()));
        }
        return uploaded;
    }

    public String deleteUnassignedImage(String publicId) throws IOException {
        Owner owner = getAuthenticatedOwner();
        if (owner == null) {
            throw new SecurityException("Authentication required.");
        }
        if (publicId == null || publicId.isBlank()) {
            throw new IllegalArgumentException("Public ID is required.");
        }
        if (!publicId.startsWith("studentpg/") || publicId.startsWith("studentpg/owners/") || publicId.startsWith("studentpg/owner-verifications/")) {
            throw new IllegalArgumentException("Invalid image public ID.");
        }
        if (pgRepository.existsByImagesPublicId(publicId)) {
            throw new IllegalStateException("Cannot delete an image that is assigned to an existing PG listing.");
        }

        if (unassignedImageUploadRepository != null) {
            com.studentpg.modules.pg.entity.UnassignedImageUpload uploadRecord =
                    unassignedImageUploadRepository.findByPublicId(publicId).orElse(null);
            if (uploadRecord != null && !owner.getId().equals(uploadRecord.getOwnerId())) {
                throw new org.springframework.security.access.AccessDeniedException("You do not have permission to delete this unassigned image.");
            }
        }

        cloudinaryService.deleteImage(publicId);
        if (unassignedImageUploadRepository != null) {
            unassignedImageUploadRepository.deleteByPublicId(publicId);
        }
        return "Image cleaned up successfully.";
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

        if (
                images == null
                        || images.length == 0
        ) {
            throw new IllegalArgumentException("At least one image is required.");
        }


        PG pg = pgRepository
                .findById(pgId)
                .orElse(null);

        if (pg == null) {
            throw new ResourceNotFoundException("PG not found.");
        }


        if (
                !owner.getId()
                        .equals(pg.getOwnerId())
        ) {
            throw new SecurityException("Access denied.");
        }


        if (pg.getImages() == null) {
            throw new IllegalStateException("PG image collection is not initialized.");
        }


        /*
         * IMPORTANT:
         *
         * Your requirement is minimum 3.
         *
         * There is NO maximum 3 here.
         */

        if (
                pg.getImages().size()
                        + images.length
                        > 10
        ) {
            throw new IllegalArgumentException("A PG can have a maximum of 10 images.");
        }


        for (
                MultipartFile image : images
                ) {


            if (!com.studentpg.common.util.ImageValidator.isValidImage(image)) {
                throw new IllegalArgumentException("Invalid image file. Only valid JPEG, PNG, WebP, and GIF images up to 5MB are allowed.");
            }


            PGImage uploadedImage =
                    cloudinaryService
                            .uploadImage(image);


            pg.getImages()
                    .add(uploadedImage);
        }


        pgRepository.save(pg);

        return "Images uploaded successfully.";
    }


    /*
     * ============================================================
     * DELETE IMAGE
     *
     * IMPORTANT:
     *
     * Owner can delete images one by one.
     *
     * We DO NOT enforce minimum 3 here.
     *
     * Why?
     *
     * Example:
     *
     * Existing: 3
     * Delete 1
     * Current: 2
     *
     * Owner should now be able to upload
     * a replacement image before final update.
     *
     * Final minimum 3 validation happens in updatePG().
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
        PG pg = pgRepository
                .findById(pgId)
                .orElse(null);

        if (pg == null) {
            throw new ResourceNotFoundException("PG not found.");
        }


        if (
                !owner.getId()
                        .equals(pg.getOwnerId())
        ) {
            throw new SecurityException("Access denied.");
        }


        if (
                pg.getImages() == null
                        || pg.getImages().isEmpty()
        ) {
            throw new ResourceNotFoundException("No images found.");
        }


        PGImage imageToDelete =
                pg.getImages()
                        .stream()
                        .filter(
                                image ->
                                        Objects.equals(
                                                image.getPublicId(),
                                                publicId
                                        )
                        )
                        .findFirst()
                        .orElse(null);


        if (imageToDelete == null) {
            throw new ResourceNotFoundException("Image not found.");
        }


        /*
         * DELETE FROM CLOUDINARY
         */

        cloudinaryService.deleteImage(
                imageToDelete.getPublicId()
        );


        /*
         * DELETE FROM DATABASE
         */

        pg.getImages()
                .removeIf(
                        image ->
                                Objects.equals(
                                        image.getPublicId(),
                                        publicId
                                )
                );


        pgRepository.save(pg);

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

        PG pg = pgRepository
                .findById(pgId)
                .orElse(null);

        if (pg == null) {
            throw new ResourceNotFoundException("PG not found.");
        }


        if (
                !owner.getId()
                        .equals(pg.getOwnerId())
        ) {
           throw new SecurityException("Access denied.");
        }


        PGImage existingImage =
                pg.getImages()
                        .stream()
                        .filter(
                                image ->
                                        Objects.equals(
                                                image.getPublicId(),
                                                publicId
                                        )
                        )
                        .findFirst()
                        .orElse(null);


        if (existingImage == null) {
            throw new ResourceNotFoundException("Image not found.");
        }


        if (!com.studentpg.common.util.ImageValidator.isValidImage(newImage)) {
            throw new IllegalArgumentException("Invalid image file. Only valid JPEG, PNG, WebP, and GIF images up to 5MB are allowed.");
        }


        /*
         * UPLOAD NEW IMAGE FIRST
         */

        PGImage uploadedImage =
                cloudinaryService
                        .uploadImage(newImage);


        int imageIndex =
                pg.getImages()
                        .indexOf(existingImage);


        pg.getImages()
                .set(
                        imageIndex,
                        uploadedImage
                );


        pgRepository.save(pg);
        /*
         * DELETE OLD IMAGE AFTER DATABASE UPDATE
         */

        cloudinaryService.deleteImage(
                existingImage.getPublicId()
        );


        return "Image replaced successfully.";
    }
}