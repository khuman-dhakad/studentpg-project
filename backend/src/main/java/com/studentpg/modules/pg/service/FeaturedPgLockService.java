package com.studentpg.modules.pg.service;

import com.mongodb.MongoException;
import com.studentpg.modules.owner.entity.Owner;
import com.studentpg.modules.owner.entity.VerificationStatus;
import com.studentpg.modules.pg.entity.ApprovalStatus;
import com.studentpg.modules.pg.entity.PG;
import org.bson.Document;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.MongoTransactionManager;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Function;

/**
 * Replica-set transaction coordinator for PG mutations that can affect featured capacity.
 *
 * <p>Uses Option B: a singleton lock document ({@code _id: "FEATURED_PG_CAP", rev: <long>})
 * inside the {@code featured_pg_slots} collection is incremented first inside every
 * participating MongoDB transaction to serialize concurrent writers across all backend
 * instances without JVM locks or duplicate PG-ID mirror arrays.
 *
 * <p>Fails closed if transaction support or the pre-initialized lock document is unavailable.
 */
@Service
public class FeaturedPgLockService {

    public static final String COLLECTION_NAME = "featured_pg_slots";
    public static final String LOCK_ID = "FEATURED_PG_CAP";
    public static final int MAX_FEATURED_PGS = 6;
    private static final int MAX_TX_TRANSIENT_RETRIES = 12;

    private static final Logger logger = LoggerFactory.getLogger(FeaturedPgLockService.class);

    private final MongoTemplate mongoTemplate;
    private final MongoTransactionManager transactionManager;

    @Autowired
    public FeaturedPgLockService(
            MongoTemplate mongoTemplate,
            MongoTransactionManager transactionManager
    ) {
        this.mongoTemplate = mongoTemplate;
        this.transactionManager = transactionManager;
    }

    public static class AmbiguousTransactionCommitException extends IllegalStateException {
        public AmbiguousTransactionCommitException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    public <T> T executeInFeaturedTransaction(Function<MongoTemplate, T> action) {
        if (mongoTemplate == null || transactionManager == null) {
            throw new IllegalStateException("Featured listing transaction infrastructure is unavailable.");
        }

        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        int attempt = 0;

        while (true) {
            try {
                return tx.execute(status -> {
                    acquireSingletonLock(mongoTemplate);
                    return action.apply(mongoTemplate);
                });
            } catch (RuntimeException ex) {
                if (hasMongoErrorLabel(ex, "UnknownTransactionCommitResult")) {
                    logger.error("Featured PG transaction commit outcome is ambiguous ({}); failing closed without retry",
                            ex.getClass().getSimpleName());
                    throw new AmbiguousTransactionCommitException(
                            "Unable to confirm listing update right now. Please refresh and check the latest status.",
                            ex
                    );
                }
                if (hasMongoErrorLabel(ex, "TransientTransactionError") && attempt < MAX_TX_TRANSIENT_RETRIES) {
                    attempt++;
                    logger.warn("Retrying transient featured PG transaction error (attempt {})", attempt);
                    backoffQuietly(attempt);
                    continue;
                }
                throw ex;
            }
        }
    }

    public void acquireSingletonLock(MongoTemplate activeTemplate) {
        Document locked = activeTemplate.findAndModify(
                Query.query(Criteria.where("_id").is(LOCK_ID)),
                new Update().inc("rev", 1L),
                FindAndModifyOptions.options().returnNew(true).upsert(false),
                Document.class,
                COLLECTION_NAME
        );
        if (locked == null) {
            throw new IllegalStateException(
                    "Featured listing lock is not initialized. Initialize featured_pg_slots before modifying featured listings."
            );
        }
    }

    public long countFeatured(MongoTemplate activeTemplate) {
        return activeTemplate.count(
                Query.query(Criteria.where("isFeatured").is(true)),
                PG.class
        );
    }

    public void assertEligibleToBeFeatured(MongoTemplate activeTemplate, PG pg) {
        if (pg == null
                || pg.getApprovalStatus() != ApprovalStatus.APPROVED
                || !pg.isPublished()
                || pg.getOwnerId() == null
                || pg.getOwnerId().isBlank()) {
            throw new IllegalStateException(
                    "Only approved, published listings owned by active, verified owners can be featured."
            );
        }
        Owner owner = activeTemplate.findById(pg.getOwnerId(), Owner.class);
        if (owner == null
                || !owner.isActive()
                || owner.getVerificationStatus() != VerificationStatus.VERIFIED) {
            throw new IllegalStateException(
                    "Only approved, published listings owned by active, verified owners can be featured."
            );
        }
    }

    public static boolean hasMongoErrorLabel(Throwable ex, String label) {
        Throwable cursor = ex;
        while (cursor != null) {
            if (cursor instanceof MongoException mongoEx && mongoEx.hasErrorLabel(label)) {
                return true;
            }
            cursor = cursor.getCause();
        }
        return false;
    }

    private void backoffQuietly(int attempt) {
        long baseMs = Math.min(40L, 5L * attempt);
        long sleepMs = baseMs + ThreadLocalRandom.current().nextLong(5L, 25L);
        try {
            Thread.sleep(sleepMs);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Listing update was interrupted. Please try again.");
        }
    }
}
