package com.studentpg.modules.search.service;

import com.mongodb.MongoException;
import com.studentpg.common.util.InputSanitizer;
import com.studentpg.modules.owner.entity.Owner;
import com.studentpg.modules.owner.entity.VerificationStatus;
import com.studentpg.modules.owner.repository.OwnerRepository;
import com.studentpg.modules.pg.entity.ApprovalStatus;
import com.studentpg.modules.pg.entity.Category;
import com.studentpg.modules.pg.entity.Gender;
import com.studentpg.modules.pg.entity.PG;
import com.studentpg.modules.pg.entity.RoomType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.dao.DataAccessException;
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
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;

@Service
public class SearchService {

    private static final Logger logger = LoggerFactory.getLogger(SearchService.class);
    private static final int MAX_KEYWORD_LENGTH = 100;
    private static final int MAX_FALLBACK_TOKENS = 5;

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
        if (!filterCriteria.isEmpty()) {
            query.addCriteria(new Criteria().andOperator(filterCriteria.toArray(new Criteria[0])));
        }
        query.with(pageable);

        try {
            List<PG> results = mongoTemplate.find(query, PG.class);

            Query countQuery = TextQuery.queryText(textCriteria);
            if (!filterCriteria.isEmpty()) {
                countQuery.addCriteria(new Criteria().andOperator(filterCriteria.toArray(new Criteria[0])));
            }

            return PageableExecutionUtils.getPage(
                    results,
                    pageable,
                    () -> mongoTemplate.count(countQuery, PG.class)
            );
        } catch (DataAccessException | MongoException ex) {
            if (!isMissingTextIndexException(ex)) {
                throw ex;
            }
            logger.warn("MongoDB text index is missing; falling back to escaped regex search. Create the pg text index in production for optimal performance.");
            return executeRegexFallbackSearch(trimmedKeyword, filterCriteria, pageable);
        }
    }

    private boolean isMissingTextIndexException(Throwable ex) {
        Throwable current = ex;
        while (current != null) {
            String message = current.getMessage();
            if (message != null && (
                    message.contains("text index required") ||
                    message.contains("IndexNotFound") ||
                    message.contains("error 27")
            )) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private Page<PG> executeRegexFallbackSearch(
            String keyword,
            List<Criteria> filterCriteria,
            Pageable pageable
    ) {
        List<String> tokens = Arrays.stream(keyword.split("\\s+"))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .limit(MAX_FALLBACK_TOKENS)
                .toList();

        List<Criteria> allCriteria = new ArrayList<>(filterCriteria);
        for (String token : tokens) {
            Pattern pattern = Pattern.compile(Pattern.quote(token), Pattern.CASE_INSENSITIVE);
            allCriteria.add(new Criteria().orOperator(
                    Criteria.where("pgName").regex(pattern),
                    Criteria.where("address").regex(pattern),
                    Criteria.where("landmark").regex(pattern),
                    Criteria.where("city").regex(pattern),
                    Criteria.where("description").regex(pattern)
            ));
        }

        Criteria combinedCriteria = new Criteria().andOperator(allCriteria.toArray(new Criteria[0]));

        Query fallbackQuery = new Query(combinedCriteria);
        fallbackQuery.with(pageable);

        List<PG> results = mongoTemplate.find(fallbackQuery, PG.class);

        Query fallbackCountQuery = new Query(combinedCriteria);

        return PageableExecutionUtils.getPage(
                results,
                pageable,
                () -> mongoTemplate.count(fallbackCountQuery, PG.class)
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
            String normalizedRoom = roomType.trim().toUpperCase(java.util.Locale.ROOT);
            if ("SHARING".equals(normalizedRoom)) {
                List<RoomType> sharingTypes = List.of(RoomType.DOUBLE, RoomType.TRIPLE, RoomType.FOUR_SHARING);
                criteria.add(new Criteria().orOperator(
                        Criteria.where("roomType").in(sharingTypes),
                        Criteria.where("roomPricing.roomType").in(sharingTypes)
                ));
            } else {
                RoomType parsedRoomType = RoomType.parse(roomType);
                if (parsedRoomType != null) {
                    criteria.add(new Criteria().orOperator(
                            Criteria.where("roomType").is(parsedRoomType),
                            Criteria.where("roomPricing.roomType").is(parsedRoomType)
                    ));
                } else {
                    criteria.add(Criteria.where("roomType").is(normalizedRoom));
                }
            }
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
