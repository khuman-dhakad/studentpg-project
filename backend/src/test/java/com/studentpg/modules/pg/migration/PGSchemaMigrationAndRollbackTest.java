package com.studentpg.modules.pg.migration;

import com.studentpg.modules.pg.service.PGSchemaMigrationService;
import com.studentpg.modules.pg.service.PGSchemaMigrationService.MigrationReport;
import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.data.mongo.DataMongoTest;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@DataMongoTest
@ActiveProfiles("test")
class PGSchemaMigrationAndRollbackTest {

    private static final String TEST_PG_ID = "legacy-migration-test-pg";

    @Autowired
    private MongoTemplate mongoTemplate;

    private PGSchemaMigrationService migrationService;

    @BeforeEach
    void setUp() {
        migrationService = new PGSchemaMigrationService(mongoTemplate);
        mongoTemplate.remove(Query.query(Criteria.where("_id").is(TEST_PG_ID)), "pgs");
    }

    @AfterEach
    void tearDown() {
        mongoTemplate.remove(Query.query(Criteria.where("_id").is(TEST_PG_ID)), "pgs");
    }

    @Test
    @DisplayName("Dry-run reports legacy PG without mutating; apply is idempotent; rollback save() vs $set verified")
    void dryRunApplyIdempotencyAndRollbackBehavior() {
        // 1. Insert legacy PG document WITHOUT propertyType, roomPricing, isFeatured, featuredUntil
        Document legacyDoc = new Document("_id", TEST_PG_ID)
                .append("pgName", "Legacy Bhopal PG")
                .append("city", "Bhopal")
                .append("roomType", "DOUBLE")
                .append("rent", 6500)
                .append("approvalStatus", "APPROVED");
        mongoTemplate.insert(legacyDoc, "pgs");

        // 2. Dry-run: must report wouldUpdate=1, updated=0, and leave document untouched
        MigrationReport dryRunReport = migrationService.migrateLegacyPGs(true);
        assertThat(dryRunReport.dryRun()).isTrue();
        assertThat(dryRunReport.wouldUpdate()).isGreaterThanOrEqualTo(1);
        assertThat(dryRunReport.updated()).isZero();

        Document afterDryRun = mongoTemplate.findById(TEST_PG_ID, Document.class, "pgs");
        assertThat(afterDryRun).isNotNull();
        assertThat(afterDryRun.containsKey("propertyType")).isFalse();
        assertThat(afterDryRun.containsKey("roomPricing")).isFalse();
        assertThat(afterDryRun.containsKey("isFeatured")).isFalse();

        // 3. Apply backfill on local studentpg_test DB
        MigrationReport applyReport = migrationService.migrateLegacyPGs(false);
        assertThat(applyReport.dryRun()).isFalse();
        assertThat(applyReport.updated()).isGreaterThanOrEqualTo(1);

        Document afterApply = mongoTemplate.findById(TEST_PG_ID, Document.class, "pgs");
        assertThat(afterApply).isNotNull();
        assertThat(afterApply.getString("propertyType")).isEqualTo("PG");
        assertThat(afterApply.getBoolean("isFeatured")).isFalse();
        @SuppressWarnings("unchecked")
        List<Document> roomPricing = (List<Document>) afterApply.get("roomPricing");
        assertThat(roomPricing).hasSize(1);
        assertThat(roomPricing.get(0).getString("roomType")).isEqualTo("DOUBLE");
        assertThat(roomPricing.get(0).get("rent")).isEqualTo(6500);

        // 4. Idempotency check: second run modifies 0 documents
        MigrationReport secondRun = migrationService.migrateLegacyPGs(false);
        assertThat(secondRun.updated()).isZero();
        assertThat(secondRun.wouldUpdate()).isZero();

        // 5. Partial $set rollback-safety check: preserves new schema fields
        mongoTemplate.updateFirst(
                Query.query(Criteria.where("_id").is(TEST_PG_ID)),
                new Update().set("pgName", "Legacy Bhopal PG Partial Update"),
                "pgs"
        );
        Document afterPartialUpdate = mongoTemplate.findById(TEST_PG_ID, Document.class, "pgs");
        assertThat(afterPartialUpdate).isNotNull();
        assertThat(afterPartialUpdate.getString("pgName")).isEqualTo("Legacy Bhopal PG Partial Update");
        assertThat(afterPartialUpdate.containsKey("roomPricing")).isTrue();
        assertThat(afterPartialUpdate.getString("propertyType")).isEqualTo("PG");

        // 6. Full-document save() rollback check: old entity without new fields DOES drop unknown fields
        Document oldCodeDoc = new Document("_id", TEST_PG_ID)
                .append("pgName", "Legacy Bhopal PG Full Save")
                .append("city", "Bhopal")
                .append("roomType", "DOUBLE")
                .append("rent", 6500)
                .append("approvalStatus", "APPROVED");
        mongoTemplate.save(oldCodeDoc, "pgs");

        Document afterOldSave = mongoTemplate.findById(TEST_PG_ID, Document.class, "pgs");
        assertThat(afterOldSave).isNotNull();
        assertThat(afterOldSave.getString("pgName")).isEqualTo("Legacy Bhopal PG Full Save");
        // Documents the exact rollback risk requested by founder: old full-doc save() drops new fields
        assertThat(afterOldSave.containsKey("roomPricing")).isFalse();
        assertThat(afterOldSave.containsKey("propertyType")).isFalse();
        assertThat(afterOldSave.containsKey("isFeatured")).isFalse();
    }
}
