package com.studentpg.modules.search.service;

import com.studentpg.common.util.InputSanitizer;
import com.studentpg.modules.owner.entity.Owner;
import com.studentpg.modules.owner.entity.VerificationStatus;
import com.studentpg.modules.owner.repository.OwnerRepository;
import com.studentpg.modules.pg.entity.ApprovalStatus;
import com.studentpg.modules.pg.entity.Category;
import com.studentpg.modules.pg.entity.Gender;
import com.studentpg.modules.pg.entity.PG;
import com.studentpg.modules.pg.entity.RoomType;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.TextCriteria;
import org.springframework.data.mongodb.core.query.TextQuery;
import org.springframework.data.support.PageableExecutionUtils;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

@Service
public class SearchService {

    private static final int MAX_KEYWORD_LENGTH = 100;

    @Autowired
    private MongoTemplate mongoTemplate;

    @Autowired
    private OwnerRepository ownerRepository;

    @Cacheable(
            value = "pgSearch",
            key = "#keyword.trim().toLowerCase() + '-' + #pageable.pageNumber + '-' + #pageable.pageSize + '-' + #pageable.sort",
            sync = true
    )
    public Page<PG> search(String keyword, Pageable pageable) {
        return searchWithFilters(keyword, null, null, null, null, null, null, null, null, null, null, null, null, pageable);
    }

    @Cacheable(
            value = "pgSearch",
            key = "(#keyword == null ? '' : #keyword.trim().toLowerCase()) + '|' + #city + '|' + #category + '|' + #gender + '|' + #minRent + '|' + #maxRent + '|' + #food + '|' + #wifi + '|' + #parking + '|' + #laundry + '|' + #roomType + '|' + #ac + '|' + #powerBackup + '|' + #pageable.pageNumber + '|' + #pageable.pageSize + '|' + #pageable.sort",
            sync = true
    )
    public Page<PG> searchWithFilters(
            String keyword,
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
        if (keyword == null || keyword.trim().isEmpty()) {
            return Page.empty(pageable);
        }

        String trimmedKeyword = keyword.trim();
        if (trimmedKeyword.length() > MAX_KEYWORD_LENGTH) {
            trimmedKeyword = trimmedKeyword.substring(0, MAX_KEYWORD_LENGTH).trim();
        }

        if (!InputSanitizer.isSafe(trimmedKeyword)) {
            return Page.empty(pageable);
        }

        List<String> verifiedOwnerIds = ownerRepository
                .findByVerificationStatusAndActiveTrue(VerificationStatus.VERIFIED)
                .stream()
                .map(Owner::getId)
                .filter(id -> id != null && !id.isBlank())
                .toList();

        if (verifiedOwnerIds.isEmpty()) {
            return Page.empty(pageable);
        }

        TextCriteria textCriteria = TextCriteria.forDefaultLanguage().matchingAny(trimmedKeyword);
        List<Criteria> filterCriteria = buildStructuredCriteria(
                verifiedOwnerIds, city, category, gender, maxRent, minRent,
                food, wifi, parking, laundry, roomType, ac, powerBackup
        );

        Query query = TextQuery.queryText(textCriteria);
        if (pageable.getSort().isUnsorted()) {
            ((TextQuery) query).sortByScore();
        }
        filterCriteria.forEach(query::addCriteria);
        query.with(pageable);

        List<PG> results = mongoTemplate.find(query, PG.class);

        Query countQuery = TextQuery.queryText(textCriteria);
        filterCriteria.forEach(countQuery::addCriteria);

        return PageableExecutionUtils.getPage(
                results,
                pageable,
                () -> mongoTemplate.count(countQuery, PG.class)
        );
    }

    private List<Criteria> buildStructuredCriteria(
            List<String> verifiedOwnerIds,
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
            Boolean powerBackup
    ) {
        List<Criteria> criteria = new ArrayList<>();
        criteria.add(Criteria.where("approvalStatus").is(ApprovalStatus.APPROVED));
        criteria.add(Criteria.where("published").ne(false));
        criteria.add(Criteria.where("ownerId").in(verifiedOwnerIds));

        if (city != null && !city.isBlank()) {
            criteria.add(Criteria.where("city").is(city.trim()));
        }
        if (category != null && !category.isBlank()) {
            Category parsedCategory = Category.parse(category);
            criteria.add(Criteria.where("category").is(parsedCategory != null ? parsedCategory : category.trim()));
        }
        if (gender != null && !gender.isBlank()) {
            Gender parsedGender = Gender.parse(gender);
            criteria.add(Criteria.where("gender").is(parsedGender != null ? parsedGender : gender.trim()));
        }
        if (maxRent != null && maxRent >= 0) {
            criteria.add(Criteria.where("rent").lte(maxRent));
        }
        if (minRent != null && minRent >= 0) {
            criteria.add(Criteria.where("rent").gte(minRent));
        }
        if (food != null) {
            criteria.add(Criteria.where("foodAvailable").is(food));
        }
        if (wifi != null) {
            criteria.add(Criteria.where("wifiAvailable").is(wifi));
        }
        if (parking != null) {
            criteria.add(Criteria.where("parkingAvailable").is(parking));
        }
        if (laundry != null) {
            criteria.add(Criteria.where("laundryAvailable").is(laundry));
        }
        if (roomType != null && !roomType.isBlank()) {
            RoomType parsedRoomType = RoomType.parse(roomType);
            criteria.add(Criteria.where("roomType").is(parsedRoomType != null ? parsedRoomType : roomType.trim()));
        }
        if (ac != null) {
            criteria.add(Criteria.where("acAvailable").is(ac));
        }
        if (powerBackup != null) {
            criteria.add(Criteria.where("powerBackup").is(powerBackup));
        }

        return criteria;
    }
}
