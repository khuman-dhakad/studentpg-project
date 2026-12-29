package com.studentpg.modules.search.controller;

import com.studentpg.common.response.PagedResponse;
import com.studentpg.common.util.PageableUtils;
import com.studentpg.modules.pg.entity.PG;
import com.studentpg.modules.search.service.SearchService;
import com.studentpg.modules.student.service.PGPublicResponseMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/search")
@RequiredArgsConstructor
public class SearchController {

    private final SearchService searchService;

    public PagedResponse<PG> search(String q, int page, int size) {
        Pageable pageable = PageableUtils.build(page, size, null, null);
        Page<PG> result = searchService.search(q, pageable);

        List<PG> sanitizedContent = result.getContent().stream()
                .map(PGPublicResponseMapper::sanitizePGForPublic)
                .toList();

        return new PagedResponse<>(
                sanitizedContent, result.getNumber(), result.getSize(),
                result.getTotalElements(), result.getTotalPages());
    }

    @GetMapping
    public PagedResponse<PG> search(
            @RequestParam String q,
            @RequestParam(required = false) String city,
            @RequestParam(required = false) String category,
            @RequestParam(required = false) String gender,
            @RequestParam(required = false) Double maxRent,
            @RequestParam(required = false) Double minRent,
            @RequestParam(required = false) Boolean food,
            @RequestParam(required = false) Boolean wifi,
            @RequestParam(required = false) Boolean parking,
            @RequestParam(required = false) Boolean laundry,
            @RequestParam(required = false) String roomType,
            @RequestParam(required = false) Boolean ac,
            @RequestParam(required = false) Boolean powerBackup,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size,
            @RequestParam(required = false) String sortBy,
            @RequestParam(defaultValue = "asc") String direction) {

        Pageable pageable = PageableUtils.build(page, size, sortBy, direction);
        Page<PG> result = searchService.searchWithFilters(
                q, city, category, gender, maxRent, minRent,
                food, wifi, parking, laundry, roomType, ac, powerBackup, pageable
        );

        List<PG> sanitizedContent = result.getContent().stream()
                .map(PGPublicResponseMapper::sanitizePGForPublic)
                .toList();

        return new PagedResponse<>(
                sanitizedContent, result.getNumber(), result.getSize(),
                result.getTotalElements(), result.getTotalPages());
    }
}
