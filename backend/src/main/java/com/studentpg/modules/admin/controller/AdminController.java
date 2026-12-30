package com.studentpg.modules.admin.controller;

import com.studentpg.common.util.PGVersionToken;
import com.studentpg.common.util.PageableUtils;
import com.studentpg.modules.admin.dto.request.ApprovePGRequest;
import com.studentpg.modules.admin.dto.request.FeaturedPGRequest;
import com.studentpg.modules.admin.dto.request.PublishPGRequest;
import com.studentpg.modules.admin.dto.request.RejectPGRequest;
import com.studentpg.modules.admin.dto.response.AdminDashboardOverviewResponse;
import com.studentpg.modules.admin.service.AdminService;
import com.studentpg.modules.pg.entity.PG;

import jakarta.validation.Valid;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import org.springframework.http.ResponseEntity;

import org.springframework.security.access.prepost.PreAuthorize;

import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/admin/pgs")
@PreAuthorize("hasRole('ADMIN')")
public class AdminController {

    private final AdminService adminService;


    public AdminController(
            AdminService adminService
    ) {

        this.adminService =
                adminService;
    }


    /*
     * =====================================================
     * GET PG LISTINGS BY STATUS
     * =====================================================
     *
     * GET /api/admin/pgs?status=ALL
     * GET /api/admin/pgs?status=PENDING
     * GET /api/admin/pgs?status=APPROVED
     * GET /api/admin/pgs?status=REJECTED
     */

    @GetMapping
public ResponseEntity<Page<PG>> getPGs(

        @RequestParam(defaultValue = "ALL")
        String status,

        @RequestParam(defaultValue = "0")
        int page,

        @RequestParam(defaultValue = "10")
        int size,

        @RequestParam(required = false)
        String sortBy,

        @RequestParam(defaultValue = "asc")
        String direction
) {

    Pageable pageable = PageableUtils.build(
            page,
            size,
            sortBy,
            direction
    );

    return ResponseEntity.ok(
            adminService.getAllPGsByStatus(
                    status,
                    pageable
            )
    );
} 


    /*
     * =====================================================
     * GET ADMIN STATISTICS
     * =====================================================
     *
     * GET /api/admin/pgs/stats
     */

    @GetMapping("/stats")
    public ResponseEntity<Map<String, Long>> getStats() {

        return ResponseEntity.ok(

                adminService.getAdminStats()

        );
    }


    /*
     * =====================================================
     * GET ADMIN DASHBOARD OVERVIEW
     * =====================================================
     *
     * GET /api/admin/pgs/dashboard-overview
     */

    @GetMapping("/dashboard-overview")
    public ResponseEntity<AdminDashboardOverviewResponse> getDashboardOverview() {

        return ResponseEntity.ok(
                adminService.getDashboardOverview()
        );
    }


    /*
     * =====================================================
     * GET PENDING PGs
     * =====================================================
     *
     * GET /api/admin/pgs/pending
     */
@PostMapping
public ResponseEntity<PG> createPG(
        @Valid @RequestBody PG pg
) {
    return ResponseEntity.status(org.springframework.http.HttpStatus.CREATED)
            .body(adminService.createPG(pg));
}

@GetMapping("/{id}")
public ResponseEntity<PG> getPGById(
        @PathVariable String id
) {

    return ResponseEntity.ok(
            adminService.getPGById(id)
    );
}

@PutMapping("/{id}")
public ResponseEntity<PG> updatePG(
        @PathVariable String id,
        @RequestParam(value = "expectedVersion", required = false) String expectedVersion,
        @Valid @RequestBody PG pg
) {
    return ResponseEntity.ok(
            adminService.updatePG(id, pg, expectedVersion)
    );
}

@PatchMapping("/{id}/publish")
public ResponseEntity<PG> setPublished(
        @PathVariable String id,
        @Valid @RequestBody PublishPGRequest request
) {
    PGVersionToken.Expectation expected = PGVersionToken.parseFromJson(request.getExpectedVersion());
    return ResponseEntity.ok(adminService.setPublished(id, request.getPublished(), expected));
}

@PatchMapping("/{id}/featured")
public ResponseEntity<PG> setFeatured(
        @PathVariable String id,
        @Valid @RequestBody FeaturedPGRequest request
) {
    PGVersionToken.Expectation expected = PGVersionToken.parseFromJson(request.getExpectedVersion());
    return ResponseEntity.ok(adminService.setFeatured(id, request.getFeatured(), expected));
}

@DeleteMapping("/{id}")
public ResponseEntity<Map<String, String>> deletePG(
        @PathVariable String id,
        @RequestParam(value = "expectedVersion", required = false) String expectedVersion
) {

    return ResponseEntity.ok(
            Map.of("message", adminService.deletePG(id, expectedVersion))
    );
}


   @GetMapping("/pending")
public ResponseEntity<Page<PG>> getPendingPGs(

        @RequestParam(defaultValue = "0")
        int page,

        @RequestParam(defaultValue = "10")
        int size,

        @RequestParam(required = false)
        String sortBy,

        @RequestParam(defaultValue = "asc")
        String direction

) {

    Pageable pageable = PageableUtils.build(
            page,
            size,
            sortBy,
            direction
    );

    return ResponseEntity.ok(
            adminService.getPendingPGs(pageable)
    );
}

    /*
     * =====================================================
     * APPROVE PG
     * =====================================================
     *
     * PATCH / PUT /api/admin/pgs/{id}/approve
     */

    @RequestMapping(value = "/{id}/approve", method = {RequestMethod.PATCH, RequestMethod.PUT})
    public ResponseEntity<Map<String, String>> approvePG(

            @PathVariable
            String id,

            @RequestBody(required = false)
            ApprovePGRequest request

    ) {
        PGVersionToken.Expectation expected =
                PGVersionToken.parseFromJson(request != null ? request.getExpectedVersion() : null);

        return ResponseEntity.ok(
                Map.of("message", adminService.approvePG(id, expected))
        );
    }


    /*
     * =====================================================
     * REJECT PG
     * =====================================================
     *
     * PATCH / POST /api/admin/pgs/{id}/reject
     *
     * Body:
     *
     * {
     *     "reason": "Required documents are missing",
     *     "expectedVersion": 0
     * }
     */

    @RequestMapping(value = "/{id}/reject", method = {RequestMethod.PATCH, RequestMethod.POST})
    public ResponseEntity<Map<String, String>> rejectPG(

            @PathVariable
            String id,

            @Valid
            @RequestBody
            RejectPGRequest request

    ) {
        PGVersionToken.Expectation expected =
                PGVersionToken.parseFromJson(request.getExpectedVersion());

        return ResponseEntity.ok(
                Map.of("message", adminService.rejectPG(id, request.getReason(), expected))
        );
    }


    /*
     * =====================================================
     * PG SEARCH SUGGESTIONS
     * =====================================================
     *
     * GET /api/admin/pgs/suggestions?query=bhopal
     */


   @GetMapping("/suggestions")
public ResponseEntity<List<String>> getSearchSuggestions(

        @RequestParam
        String query

) {

    return ResponseEntity.ok(
            adminService.getSearchSuggestions(query)
    );
}
}