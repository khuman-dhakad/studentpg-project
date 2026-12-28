package com.studentpg.modules.student.service;

import com.studentpg.modules.owner.entity.Owner;
import com.studentpg.modules.pg.entity.PG;
import com.studentpg.modules.student.dto.response.PGDetailsResponse;
import org.junit.jupiter.api.Test;

import com.studentpg.modules.student.dto.response.OwnerSummaryResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PGPublicResponseMapperTest {

    private final PGPublicResponseMapper mapper = new PGPublicResponseMapper();

    @Test
    void mapsOwnerSummaryWithoutSensitiveFields() {
        PG pg = new PG();
        pg.setId("pg-1");
        pg.setPgName("Sunset PG");
        pg.setCity("Bhopal");
        pg.setState("MP");
        pg.setOwnerId("owner-1");

        Owner owner = new Owner();
        owner.setId("owner-1");
        owner.setName("Thakur Nikhil");
        owner.setEmail("tn8673436@gmail.com");
        owner.setPhone("8604325848");
        owner.setWhatsappNumber("8604325848");
        owner.setPassword("secret");

        pg.setApprovedBy("admin@studentpg.com");
        pg.setApprovedAt(java.time.Instant.now());
        pg.setRejectedBy("admin@studentpg.com");
        pg.setRejectedAt(java.time.Instant.now());
        pg.setRejectionReason("Internal moderation notes");

        PGDetailsResponse response = mapper.toPublicResponse(pg, owner);

        assertNotNull(response);
        assertEquals("pg-1", response.getId());
        assertEquals("Sunset PG", response.getPgName());
        assertNotNull(response.getOwner());
        assertEquals("owner-1", response.getOwner().getId());
        assertEquals("Thakur Nikhil", response.getOwner().getName());
        assertEquals("8604325848", response.getOwner().getPhone());
        assertEquals("8604325848", response.getOwner().getWhatsappNumber());
        assertThrows(NoSuchMethodException.class, () -> OwnerSummaryResponse.class.getMethod("getPassword"));
        assertThrows(NoSuchMethodException.class, () -> OwnerSummaryResponse.class.getMethod("getEmail"));

        // Verify sensitive admin audit and moderation fields are NOT exposed to public students
        org.junit.jupiter.api.Assertions.assertNull(response.getApprovedBy(), "Public response must not expose admin email");
        org.junit.jupiter.api.Assertions.assertNull(response.getRejectedBy(), "Public response must not expose rejector email");
        org.junit.jupiter.api.Assertions.assertNull(response.getRejectionReason(), "Public response must not expose rejection reason");
        org.junit.jupiter.api.Assertions.assertNull(response.getApprovedAt(), "Public response must not expose approval timestamp");
        org.junit.jupiter.api.Assertions.assertNull(response.getRejectedAt(), "Public response must not expose rejection timestamp");
    }
}
