package com.studentpg.modules.pg.repository;

import com.studentpg.modules.pg.entity.PG;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.data.mongodb.repository.Query;

import org.springframework.stereotype.Repository;
import java.math.BigDecimal;

import java.util.List;
import java.util.Optional;
import com.studentpg.modules.pg.entity.ApprovalStatus;
import com.studentpg.modules.pg.entity.Gender;

@Repository
public interface PGRepository
        extends MongoRepository<PG, String> {


    /*
     * ============================================================
     * OWNER QUERIES
     * ============================================================
     */

    List<PG> findByOwnerId(
            String ownerId
    );


    Page<PG> findByOwnerId(
            String ownerId,
            Pageable pageable
    );


    boolean existsByIdAndOwnerId(
            String id,
            String ownerId
    );


    /*
     * ============================================================
     * APPROVAL STATUS
     * ============================================================
     */

    List<PG> findByApprovalStatus(
ApprovalStatus approvalStatus
);


    Page<PG> findByApprovalStatus(
            ApprovalStatus approvalStatus,
            Pageable pageable
    );

    @Query("{ 'approvalStatus': ?0, 'ownerId': { $in: ?1 }, 'published': { $ne: false } }")
    Page<PG> findByApprovalStatusAndOwnerIdIn(
            ApprovalStatus approvalStatus,
            List<String> ownerIds,
            Pageable pageable
    );

    Optional<PG> findByIdAndApprovalStatus(
            String id,
            ApprovalStatus approvalStatus
    );


    /*
     * ============================================================
     * FILTERING
     * ============================================================
     */

    Page<PG> findByApprovalStatusAndCity(
            ApprovalStatus approvalStatus,
            String city,
            Pageable pageable
    );

    @Query("{ 'approvalStatus': ?0, 'city': ?1, 'ownerId': { $in: ?2 }, 'published': { $ne: false } }")
    Page<PG> findByApprovalStatusAndCityAndOwnerIdIn(
            ApprovalStatus approvalStatus,
            String city,
            List<String> ownerIds,
            Pageable pageable
    );

    Page<PG> findByApprovalStatusAndGender(
            ApprovalStatus approvalStatus,
            Gender gender,
            Pageable pageable
    );

    @Query("{ 'approvalStatus': ?0, 'gender': ?1, 'ownerId': { $in: ?2 }, 'published': { $ne: false } }")
    Page<PG> findByApprovalStatusAndGenderAndOwnerIdIn(
            ApprovalStatus approvalStatus,
            Gender gender,
            List<String> ownerIds,
            Pageable pageable
    );

    Page<PG> findByApprovalStatusAndRentLessThanEqual(
            ApprovalStatus approvalStatus,
            BigDecimal rent,
            Pageable pageable
    );

    @Query("{ 'approvalStatus': ?0, 'rent': { $lte: ?1 }, 'ownerId': { $in: ?2 }, 'published': { $ne: false } }")
    Page<PG> findByApprovalStatusAndRentLessThanEqualAndOwnerIdIn(
            ApprovalStatus approvalStatus,
            BigDecimal rent,
            List<String> ownerIds,
            Pageable pageable
    );


    /*
     * ============================================================
     * OWNER DELETE
     * ============================================================
     */

    void deleteByIdAndOwnerId(
            String id,
            String ownerId
    );


    /*
     * ============================================================
     * ADMIN SEARCH SUGGESTIONS
     * ============================================================
     *
     * PG entity field:
     *
     * private String pgName;
     *
     */

  List<PG> findTop8ByApprovalStatusAndPgNameContainingIgnoreCase(
        ApprovalStatus approvalStatus,
        String pgName
);


    /*
     * ============================================================
     * ADMIN STATISTICS
     * ============================================================
     */

    long countByApprovalStatus(
            ApprovalStatus approvalStatus
    );

    @Query(value = "{ 'isFeatured': true }", count = true)
    long countByIsFeaturedTrue();

    @Query(value = "{ 'images.publicId': ?0 }", exists = true)
    boolean existsByImagesPublicId(String publicId);
}