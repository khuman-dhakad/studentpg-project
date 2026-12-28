package com.studentpg.modules.pg.service;

import com.mongodb.client.result.UpdateResult;
import org.bson.Document;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * Safe, additive, idempotent schema backfill service for PG documents.
 * Defaults to dry-run reporting; never runs automatically on application startup.
 */
@Service
public class PGSchemaMigrationService {

    private static final String COLLECTION = "pgs";

    private final MongoTemplate mongoTemplate;

    public PGSchemaMigrationService(MongoTemplate mongoTemplate) {
        this.mongoTemplate = mongoTemplate;
    }

    public MigrationReport migrateLegacyPGs(boolean dryRun) {
        List<Document> docs = mongoTemplate.findAll(Document.class, COLLECTION);
        int scanned = 0;
        int wouldUpdate = 0;
        int updated = 0;
        int skipped = 0;

        for (Document doc : docs) {
            scanned++;
            Object id = doc.get("_id");
            if (id == null) {
                skipped++;
                continue;
            }

            Update update = new Update();
            boolean needsUpdate = false;

            if (!doc.containsKey("propertyType") || doc.get("propertyType") == null) {
                update.set("propertyType", "PG");
                needsUpdate = true;
            }

            if (!doc.containsKey("isFeatured") || doc.get("isFeatured") == null) {
                update.set("isFeatured", false);
                needsUpdate = true;
            }

            Object existingPricing = doc.get("roomPricing");
            if (!doc.containsKey("roomPricing") || existingPricing == null) {
                Object roomType = doc.get("roomType");
                Object rent = doc.get("rent");
                if (roomType != null && rent != null) {
                    Document entry = new Document("roomType", roomType.toString())
                            .append("rent", rent);
                    update.set("roomPricing", List.of(entry));
                    needsUpdate = true;
                }
            }

            if (!needsUpdate) {
                skipped++;
                continue;
            }

            wouldUpdate++;
            if (!dryRun) {
                UpdateResult result = mongoTemplate.updateFirst(
                        Query.query(Criteria.where("_id").is(id)),
                        update,
                        COLLECTION
                );
                if (result.getModifiedCount() > 0) {
                    updated++;
                }
            }
        }

        return new MigrationReport(dryRun, scanned, wouldUpdate, updated, skipped);
    }

    public record MigrationReport(
            boolean dryRun,
            int scanned,
            int wouldUpdate,
            int updated,
            int skipped
    ) {}
}
