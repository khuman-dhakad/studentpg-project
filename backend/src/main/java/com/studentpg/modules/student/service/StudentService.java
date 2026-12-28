package com.studentpg.modules.student.service;

import com.studentpg.common.exception.ResourceNotFoundException;
import com.studentpg.modules.owner.entity.Owner;
import com.studentpg.modules.owner.entity.VerificationStatus;
import com.studentpg.modules.owner.repository.OwnerRepository;
import com.studentpg.modules.pg.entity.ApprovalStatus;
import com.studentpg.modules.pg.entity.Category;
import com.studentpg.modules.pg.entity.Gender;
import com.studentpg.modules.pg.entity.PG;
import com.studentpg.modules.pg.repository.PGRepository;
import com.studentpg.modules.student.dto.response.PGDetailsResponse;
import com.studentpg.modules.student.dto.response.PGSuggestionResponse;

import org.springframework.cache.annotation.Cacheable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.support.PageableExecutionUtils;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

@Service
public class StudentService {

    private final PGRepository pgRepository;
    private final MongoTemplate mongoTemplate;
    private final OwnerRepository ownerRepository;
    private final PGPublicResponseMapper responseMapper;

    public StudentService(
            PGRepository pgRepository,
            MongoTemplate mongoTemplate,
            OwnerRepository ownerRepository,
            PGPublicResponseMapper responseMapper
    ) {
        this.pgRepository = pgRepository;
        this.mongoTemplate = mongoTemplate;
        this.ownerRepository = ownerRepository;
        this.responseMapper = responseMapper;
    }

    /**
     * Public visibility double gate: only IDs of active, KYC-verified owners are returned.
     */
    private List<String> getVerifiedActiveOwnerIds() {
        return ownerRepository.findByVerificationStatusAndActiveTrue(VerificationStatus.VERIFIED)
                .stream()
                .map(Owner::getId)
                .filter(id -> id != null && !id.isBlank())
                .toList();
    }

    /**
     * Fetch only approved PG listings belonging to verified, active owners.
     */
    @Cacheable(
            value = "approvedPgs",
            key = "#pageable.pageNumber + '-' + #pageable.pageSize + '-' + #pageable.sort",
            sync = true
    )
    public Page<PG> getApprovedPGs(Pageable pageable) {
        List<String> verifiedOwnerIds = getVerifiedActiveOwnerIds();
        if (verifiedOwnerIds.isEmpty()) {
            return Page.empty(pageable);
        }
        return pgRepository.findByApprovalStatusAndOwnerIdIn(
                ApprovalStatus.APPROVED,
                verifiedOwnerIds,
                pageable
        );
    }

    /**
     * Fetch one publicly visible PG by ID.
     * Throws 404 when the PG is missing, not APPROVED, or owned by an unverified/inactive owner.
     */
    @Cacheable(value = "pgDetails", key = "#id", sync = true)
    public PGDetailsResponse getPGDetails(String id) {
        if (id == null || id.isBlank()) {
            throw new ResourceNotFoundException("PG listing not found.");
        }

        PG pg = pgRepository
                .findByIdAndApprovalStatus(id, ApprovalStatus.APPROVED)
                .orElseThrow(() -> new ResourceNotFoundException("PG listing not found."));

        if (!pg.isPublished() || pg.getOwnerId() == null || pg.getOwnerId().isBlank()) {
            throw new ResourceNotFoundException("PG listing not found.");
        }

        Owner owner = ownerRepository.findById(pg.getOwnerId()).orElse(null);
        if (owner == null || !owner.isActive() || owner.getVerificationStatus() != VerificationStatus.VERIFIED) {
            throw new ResourceNotFoundException("PG listing not found.");
        }

        return responseMapper.toPublicResponse(pg, owner);
    }

    /**
     * Search publicly visible PGs by exact city.
     */
    public Page<PG> searchByCity(String city, Pageable pageable) {
        if (city == null || city.isBlank()) {
            return Page.empty(pageable);
        }
        List<String> verifiedOwnerIds = getVerifiedActiveOwnerIds();
        if (verifiedOwnerIds.isEmpty()) {
            return Page.empty(pageable);
        }
        return pgRepository.findByApprovalStatusAndCityAndOwnerIdIn(
                ApprovalStatus.APPROVED,
                city.trim(),
                verifiedOwnerIds,
                pageable
        );
    }

    /**
     * Filter publicly visible PGs by gender/category.
     */
    public Page<PG> filterByGender(String gender, Pageable pageable) {
        if (gender == null || gender.isBlank()) {
            return Page.empty(pageable);
        }
        Gender genderEnum = Gender.parse(gender);
        if (genderEnum == null) {
            return Page.empty(pageable);
        }
        List<String> verifiedOwnerIds = getVerifiedActiveOwnerIds();
        if (verifiedOwnerIds.isEmpty()) {
            return Page.empty(pageable);
        }
        return pgRepository.findByApprovalStatusAndGenderAndOwnerIdIn(
                ApprovalStatus.APPROVED,
                genderEnum,
                verifiedOwnerIds,
                pageable
        );
    }

    /**
     * Filter publicly visible PGs by maximum rent.
     */
    public Page<PG> filterByRent(double rent, Pageable pageable) {
        if (rent < 0) {
            return Page.empty(pageable);
        }
        List<String> verifiedOwnerIds = getVerifiedActiveOwnerIds();
        if (verifiedOwnerIds.isEmpty()) {
            return Page.empty(pageable);
        }
        return pgRepository.findByApprovalStatusAndRentLessThanEqualAndOwnerIdIn(
                ApprovalStatus.APPROVED,
                BigDecimal.valueOf(rent),
                verifiedOwnerIds,
                pageable
        );
    }

    /**
     * Search suggestions for PG name and city.
     * Only approved PGs of verified, active owners are exposed.
     */
    @Cacheable(value = "searchSuggestions", key = "#query.trim().toLowerCase()", sync = true)
    public List<PGSuggestionResponse> getSearchSuggestions(String query) {
        if (query == null || query.trim().length() < 2) {
            return List.of();
        }
        List<String> verifiedOwnerIds = getVerifiedActiveOwnerIds();
        if (verifiedOwnerIds.isEmpty()) {
            return List.of();
        }

        query = query.trim();
        if (query.length() > 50) {
            query = query.substring(0, 50).trim();
        }

        Query mongoQuery = new Query();
        mongoQuery.addCriteria(
                new Criteria().andOperator(
                        Criteria.where("approvalStatus").is(ApprovalStatus.APPROVED),
                        Criteria.where("published").ne(false),
                        Criteria.where("ownerId").in(verifiedOwnerIds),
                        new Criteria().orOperator(
                                Criteria.where("pgName").regex("^" + Pattern.quote(query), "i"),
                                Criteria.where("city").regex("^" + Pattern.quote(query), "i")
                        )
                )
        );

        mongoQuery
                .limit(8)
                .fields()
                .include("_id")
                .include("pgName")
                .include("address")
                .include("city")
                .include("state");

        return mongoTemplate
                .find(mongoQuery, PG.class)
                .stream()
                .map(pg -> new PGSuggestionResponse(
                        pg.getId(),
                        pg.getPgName(),
                        pg.getAddress(),
                        pg.getCity(),
                        pg.getState()
                ))
                .toList();
    }

    /**
     * Dynamic filter for publicly visible PGs.
     */
    public Page<PG> filterPGs(
            String city,
            String category,
            String gender,
            Double maxRent,
            Double minRent,
            Boolean food,
            Boolean wifi,
            Boolean parking,
            Boolean laundry,
            String roomType,
            Boolean ac,
            Boolean powerBackup,
            Pageable pageable
    ) {
        List<String> verifiedOwnerIds = getVerifiedActiveOwnerIds();
        if (verifiedOwnerIds.isEmpty()) {
            return Page.empty(pageable);
        }

        List<Criteria> criteriaList = new ArrayList<>();
        criteriaList.add(Criteria.where("approvalStatus").is(ApprovalStatus.APPROVED));
        criteriaList.add(Criteria.where("published").ne(false));
        criteriaList.add(Criteria.where("ownerId").in(verifiedOwnerIds));

        if (city != null && !city.isBlank()) {
            criteriaList.add(Criteria.where("city").is(city.trim()));
        }
        if (category != null && !category.isBlank()) {
            Category parsedCategory = Category.parse(category);
            criteriaList.add(Criteria.where("category").is(parsedCategory != null ? parsedCategory : category.trim().toUpperCase(java.util.Locale.ROOT)));
        }
        if (gender != null && !gender.isBlank()) {
            Gender parsedGender = Gender.parse(gender);
            criteriaList.add(Criteria.where("gender").is(parsedGender != null ? parsedGender : gender.trim().toUpperCase(java.util.Locale.ROOT)));
        }
        if (maxRent != null && maxRent >= 0) {
            criteriaList.add(Criteria.where("rent").lte(maxRent));
        }
        if (minRent != null && minRent >= 0) {
            criteriaList.add(Criteria.where("rent").gte(minRent));
        }
        if (food != null) {
            criteriaList.add(Criteria.where("foodAvailable").is(food));
        }
        if (wifi != null) {
            criteriaList.add(Criteria.where("wifiAvailable").is(wifi));
        }
        if (parking != null) {
            criteriaList.add(Criteria.where("parkingAvailable").is(parking));
        }
        if (laundry != null) {
            criteriaList.add(Criteria.where("laundryAvailable").is(laundry));
        }
        if (roomType != null && !roomType.isBlank()) {
            String normalizedRoom = roomType.trim().toUpperCase(java.util.Locale.ROOT);
            if ("SHARING".equals(normalizedRoom)) {
                List<com.studentpg.modules.pg.entity.RoomType> sharingTypes = List.of(
                        com.studentpg.modules.pg.entity.RoomType.DOUBLE,
                        com.studentpg.modules.pg.entity.RoomType.TRIPLE,
                        com.studentpg.modules.pg.entity.RoomType.FOUR_SHARING
                );
                criteriaList.add(new Criteria().orOperator(
                        Criteria.where("roomType").in(sharingTypes),
                        Criteria.where("roomPricing.roomType").in(sharingTypes)
                ));
            } else {
                com.studentpg.modules.pg.entity.RoomType parsedRoomType = com.studentpg.modules.pg.entity.RoomType.parse(roomType);
                if (parsedRoomType != null) {
                    criteriaList.add(new Criteria().orOperator(
                            Criteria.where("roomType").is(parsedRoomType),
                            Criteria.where("roomPricing.roomType").is(parsedRoomType)
                    ));
                } else {
                    criteriaList.add(Criteria.where("roomType").is(normalizedRoom));
                }
            }
        }
        if (ac != null) {
            criteriaList.add(Criteria.where("acAvailable").is(ac));
        }
        if (powerBackup != null) {
            criteriaList.add(Criteria.where("powerBackup").is(powerBackup));
        }

        Query query = new Query(new Criteria().andOperator(criteriaList.toArray(new Criteria[0])));
        query.with(pageable);
        List<PG> results = mongoTemplate.find(query, PG.class);
        Query countQuery = Query.of(query).limit(-1).skip(-1);

        return PageableExecutionUtils.getPage(
                results,
                pageable,
                () -> mongoTemplate.count(countQuery, PG.class)
        );
    }
}
