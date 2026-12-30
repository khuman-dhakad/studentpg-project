package com.studentpg.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mongodb.MongoCommandException;
import com.mongodb.MongoException;
import com.mongodb.ServerAddress;
import com.studentpg.common.exception.ConflictException;
import com.studentpg.common.exception.GlobalExceptionHandler;
import com.studentpg.common.util.PGVersionToken;
import com.studentpg.modules.admin.controller.AdminController;
import com.studentpg.modules.admin.service.AdminService;
import com.studentpg.modules.pg.controller.PGController;
import com.studentpg.modules.pg.entity.PG;
import com.studentpg.modules.pg.entity.PGImage;
import com.studentpg.modules.pg.service.FeaturedPgLockService;
import com.studentpg.modules.pg.service.PGService;
import org.bson.BsonDocument;
import org.bson.Document;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.MongoTransactionManager;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class Batch3UnitAndControllerTest {

    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();

    @Test
    void pgImageEqualityAndHashCodeMatchExactPublicIdAndUrl() {
        PGImage a1 = new PGImage("studentpg/a", "https://res.cloudinary.com/demo/image/upload/v1/studentpg/a.jpg");
        PGImage a2 = new PGImage("studentpg/a", "https://res.cloudinary.com/demo/image/upload/v1/studentpg/a.jpg");
        PGImage diffUrl = new PGImage("studentpg/a", "https://res.cloudinary.com/demo/image/upload/v2/studentpg/a.jpg");
        PGImage trailingSpace = new PGImage("studentpg/a", "https://res.cloudinary.com/demo/image/upload/v1/studentpg/a.jpg ");
        PGImage diffId = new PGImage("studentpg/b", "https://res.cloudinary.com/demo/image/upload/v1/studentpg/a.jpg");

        assertThat(a1).isEqualTo(a2);
        assertThat(a1.hashCode()).isEqualTo(a2.hashCode());
        assertThat(a1).isNotEqualTo(diffUrl);
        assertThat(a1).isNotEqualTo(trailingSpace);
        assertThat(a1).isNotEqualTo(diffId);
        assertThat(a1).isNotEqualTo(null);
    }

    @Test
    void pgVersionTokenStrictlyValidatesNumericLegacyMissingAndMalformedValues() throws Exception {
        assertThat(PGVersionToken.parseRequired("0").isLegacy()).isFalse();
        assertThat(PGVersionToken.parseRequired("0").getVersion()).isEqualTo(0L);
        assertThat(PGVersionToken.parseRequired("12").getVersion()).isEqualTo(12L);
        assertThat(PGVersionToken.parseRequired("legacy").isLegacy()).isTrue();

        assertThatThrownBy(() -> PGVersionToken.parseRequired(null)).isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> PGVersionToken.parseRequired("   ")).isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> PGVersionToken.parseRequired("-1")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PGVersionToken.parseRequired("01")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PGVersionToken.parseRequired("1.0")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PGVersionToken.parseRequired("abc")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PGVersionToken.parseRequired("LEGACY")).isInstanceOf(IllegalArgumentException.class);

        assertThat(PGVersionToken.parseFromJson(mapper.readTree("0")).getVersion()).isEqualTo(0L);
        assertThat(PGVersionToken.parseFromJson(mapper.readTree("\"legacy\"")).isLegacy()).isTrue();
        assertThatThrownBy(() -> PGVersionToken.parseFromJson(mapper.readTree("null"))).isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> PGVersionToken.parseFromJson(null)).isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> PGVersionToken.parseFromJson(mapper.readTree("-2"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PGVersionToken.parseFromJson(mapper.readTree("1.5"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PGVersionToken.parseFromJson(mapper.readTree("999999999999999999999999999"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PGVersionToken.parseFromJson(mapper.readTree("true"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PGVersionToken.parseFromJson(mapper.readTree("{}"))).isInstanceOf(IllegalArgumentException.class);

        assertThatThrownBy(() -> PGVersionToken.resolveForUpdate(null, null)).isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> PGVersionToken.resolveForUpdate("", 0L)).isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> PGVersionToken.resolveForUpdate("legacy", 0L)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PGVersionToken.resolveForUpdate("2", 1L)).isInstanceOf(IllegalArgumentException.class);
        assertThat(PGVersionToken.resolveForUpdate("2", 2L).getVersion()).isEqualTo(2L);
        assertThat(PGVersionToken.resolveForUpdate("legacy", null).isLegacy()).isTrue();

        PG legacyPg = new PG();
        legacyPg.setVersion(null);
        PGVersionToken.assertMatches(legacyPg, PGVersionToken.Expectation.legacy());
        assertThatThrownBy(() -> PGVersionToken.assertMatches(legacyPg, PGVersionToken.Expectation.numeric(0L)))
                .isInstanceOf(ConflictException.class);

        PG versionedPg = new PG();
        versionedPg.setVersion(0L);
        PGVersionToken.assertMatches(versionedPg, PGVersionToken.Expectation.numeric(0L));
        assertThatThrownBy(() -> PGVersionToken.assertMatches(versionedPg, PGVersionToken.Expectation.legacy()))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void featuredLockServiceRetriesTransientErrorAndFailsClosedOnAmbiguousCommitOrMissingLock() {
        // Missing lock infrastructure fails closed.
        FeaturedPgLockService unavailable = new FeaturedPgLockService(null, null);
        assertThatThrownBy(() -> unavailable.executeInFeaturedTransaction(mt -> "x"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("unavailable");

        MongoTemplate mt = mock(MongoTemplate.class);
        MongoTransactionManager txManager = mock(MongoTransactionManager.class);
        TransactionStatus status = new SimpleTransactionStatus();
        when(txManager.getTransaction(any())).thenReturn(status);
        FeaturedPgLockService lockService = new FeaturedPgLockService(mt, txManager);

        // Missing singleton lock document fails closed (upsert=false).
        when(mt.findAndModify(any(Query.class), any(Update.class), any(FindAndModifyOptions.class),
                eq(Document.class), eq(FeaturedPgLockService.COLLECTION_NAME)))
                .thenReturn(null);
        assertThatThrownBy(() -> lockService.executeInFeaturedTransaction(t -> "x"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("not initialized");

        // TransientTransactionError retries and succeeds once.
        when(mt.findAndModify(any(Query.class), any(Update.class), any(FindAndModifyOptions.class),
                eq(Document.class), eq(FeaturedPgLockService.COLLECTION_NAME)))
                .thenReturn(new Document("_id", FeaturedPgLockService.LOCK_ID).append("rev", 1L));
        AtomicInteger calls = new AtomicInteger();
        String result = lockService.executeInFeaturedTransaction(t -> {
            if (calls.incrementAndGet() == 1) {
                MongoException transientEx = new MongoCommandException(
                        new BsonDocument("ok", new org.bson.BsonInt32(0)),
                        new ServerAddress("127.0.0.1", 27017));
                transientEx.addLabel("TransientTransactionError");
                throw transientEx;
            }
            return "committed";
        });
        assertThat(result).isEqualTo("committed");
        assertThat(calls.get()).isEqualTo(2);

        // UnknownTransactionCommitResult fails closed IMMEDIATELY without retry.
        AtomicInteger ambiguousCalls = new AtomicInteger();
        assertThatThrownBy(() -> lockService.executeInFeaturedTransaction(t -> {
            ambiguousCalls.incrementAndGet();
            MongoException ambiguous = new MongoException("commit timeout");
            ambiguous.addLabel("UnknownTransactionCommitResult");
            throw ambiguous;
        })).isInstanceOf(FeaturedPgLockService.AmbiguousTransactionCommitException.class);
        assertThat(ambiguousCalls.get()).isEqualTo(1);
    }

    @Test
    void controllersExposeExpectedVersionTypedContractsAndReturn400OnMalformedJson() throws Exception {
        AdminService adminService = mock(AdminService.class);
        PGService pgService = mock(PGService.class);
        MockMvc adminMvc = MockMvcBuilders.standaloneSetup(new AdminController(adminService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(mapper))
                .build();
        MockMvc ownerMvc = MockMvcBuilders.standaloneSetup(new PGController(pgService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(mapper))
                .build();

        PG pgOut = new PG();
        pgOut.setId("pg-1");
        when(adminService.setPublished(eq("pg-1"), eq(false), any())).thenReturn(pgOut);
        when(adminService.setFeatured(eq("pg-1"), eq(true), any())).thenReturn(pgOut);
        when(adminService.approvePG(eq("pg-1"), any())).thenReturn("PG approved successfully");
        when(adminService.rejectPG(eq("pg-1"), eq("Blurry images"), any())).thenReturn("PG rejected successfully");
        when(adminService.deletePG(eq("pg-1"), eq("0"))).thenReturn("PG deleted successfully.");

        adminMvc.perform(patch("/api/admin/pgs/pg-1/publish")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"published\":false,\"expectedVersion\":0}"))
                .andExpect(status().isOk());
        adminMvc.perform(patch("/api/admin/pgs/pg-1/featured")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"featured\":true,\"expectedVersion\":\"legacy\"}"))
                .andExpect(status().isOk());
        adminMvc.perform(put("/api/admin/pgs/pg-1/approve")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isConflict());
        adminMvc.perform(put("/api/admin/pgs/pg-1/approve")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedVersion\":0}"))
                .andExpect(status().isOk());
        adminMvc.perform(post("/api/admin/pgs/pg-1/reject")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Blurry images\",\"expectedVersion\":0}"))
                .andExpect(status().isOk());
        adminMvc.perform(patch("/api/admin/pgs/pg-1/publish")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"published\":\"not-a-bool\",\"expectedVersion\":0}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Invalid request payload."));
        adminMvc.perform(delete("/api/admin/pgs/pg-1").param("expectedVersion", "0"))
                .andExpect(status().isOk());

        MockMultipartFile file = new MockMultipartFile("image", "a.png", "image/png", new byte[]{1});
        MockMultipartFile images = new MockMultipartFile("images", "a.png", "image/png", new byte[]{1});
        when(pgService.deletePG("pg-1", "0")).thenReturn("deleted");
        when(pgService.uploadImages(eq("pg-1"), any(), eq("0"))).thenReturn("uploaded");
        when(pgService.deleteImage("pg-1", "studentpg/a", "0")).thenReturn("img deleted");
        when(pgService.replaceImage(eq("pg-1"), eq("studentpg/a"), any(), eq("0"))).thenReturn("replaced");

        ownerMvc.perform(delete("/api/owner/pgs/pg-1").param("expectedVersion", "0"))
                .andExpect(status().isOk());
        ownerMvc.perform(multipart("/api/owner/pgs/pg-1/images").file(images).param("expectedVersion", "0"))
                .andExpect(status().isOk());
        ownerMvc.perform(delete("/api/owner/pgs/pg-1/images")
                        .param("publicId", "studentpg/a")
                        .param("expectedVersion", "0"))
                .andExpect(status().isOk());
        ownerMvc.perform(multipart("/api/owner/pgs/pg-1/images")
                        .file(file)
                        .param("publicId", "studentpg/a")
                        .param("expectedVersion", "0")
                        .with(req -> { req.setMethod("PUT"); return req; }))
                .andExpect(status().isOk());

        verify(pgService, times(1)).replaceImage(eq("pg-1"), eq("studentpg/a"), any(), eq("0"));
    }

    @Test
    @DisplayName("C2: StrictGeoJsonPointDeserializer rejects malformed GeoJSON while preserving omitted, null, and valid Point round-trip")
    void strictGeoJsonPointDeserializerRejectsMalformedAndPreservesRoundTripAndNull() throws Exception {
        com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper()
                .findAndRegisterModules()
                .configure(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, true);

        // Omitted location -> locationProvided=false
        PG omitted = mapper.readValue("{}", PG.class);
        assertThat(omitted.isLocationProvided()).isFalse();

        // Explicit null -> locationProvided=true, suppliedLocation=null
        PG cleared = mapper.readValue("{\"location\":null}", PG.class);
        assertThat(cleared.isLocationProvided()).isTrue();
        assertThat(cleared.getSuppliedLocation()).isNull();

        // Valid RFC 7946 Point and Spring Data echoed {x, y, type, coordinates}
        PG rfc = mapper.readValue("{\"location\":{\"type\":\"Point\",\"coordinates\":[77.4343,23.2332]}}", PG.class);
        assertThat(rfc.isLocationProvided()).isTrue();
        assertThat(rfc.getSuppliedLocation()).isEqualTo(new org.springframework.data.mongodb.core.geo.GeoJsonPoint(77.4343, 23.2332));

        PG roundTrip = mapper.readValue(
                "{\"location\":{\"x\":77.4343,\"y\":23.2332,\"type\":\"Point\",\"coordinates\":[77.4343,23.2332]}}",
                PG.class
        );
        assertThat(roundTrip.getSuppliedLocation()).isEqualTo(new org.springframework.data.mongodb.core.geo.GeoJsonPoint(77.4343, 23.2332));

        // Malformed shapes must fail Jackson deserialization (mapped to HTTP 400 by GlobalExceptionHandler)
        String[] invalidPayloads = new String[]{
                "{\"location\":{\"x\":12.0,\"y\":20.0}}",
                "{\"location\":{\"type\":\"Polygon\",\"coordinates\":[[[0,0],[1,0],[1,1],[0,0]]]}}",
                "{\"location\":{\"type\":\"Point\",\"coordinates\":[77.4343]}}",
                "{\"location\":{\"type\":\"Point\",\"coordinates\":[\"77.4343\",23.2332]}}",
                "{\"location\":{\"x\":12.0,\"y\":20.0,\"type\":\"Point\",\"coordinates\":[77.4343,23.2332]}}",
                "{\"location\":{\"type\":\"Point\",\"coordinates\":[77.4343,23.2332],\"extra\":true}}",
                "{\"location\":\"not-an-object\"}"
        };
        for (String payload : invalidPayloads) {
            assertThatThrownBy(() -> mapper.readValue(payload, PG.class))
                    .isInstanceOf(com.fasterxml.jackson.core.JsonProcessingException.class);
        }
    }
}
