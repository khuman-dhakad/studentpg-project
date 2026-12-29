package com.studentpg.modules.owner.service;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.FindOneAndUpdateOptions;
import com.mongodb.client.model.ReturnDocument;
import org.bson.Document;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.util.Date;
import java.util.List;

/**
 * Persistent, multi-instance atomic rolling-hour rate limiter backed by MongoDB {@code otp_rate_limits}.
 * Uses keyed HMAC document IDs so plaintext emails are never stored.
 * Fails closed when MongoDB is unavailable.
 *
 * Deployment note (MONGO_AUTO_INDEX=false): optional TTL cleanup index for Atlas (Batch 5 prerequisite):
 * db.otp_rate_limits.createIndex({ expiresAt: 1 }, { expireAfterSeconds: 0, name: "otp_rate_limits_ttl_idx" })
 */
@Service
public class OtpRateLimitService {

    public static final String COLLECTION_NAME = "otp_rate_limits";
    public static final long COOLDOWN_MILLIS = 60_000L;
    public static final long ROLLING_WINDOW_MILLIS = 60L * 60L * 1000L;
    public static final int MAX_ISSUANCES_PER_HOUR = 5;
    public static final int MAX_PASSWORD_FAILURES_PER_HOUR = 5;

    private static final Logger logger = LoggerFactory.getLogger(OtpRateLimitService.class);

    public enum Status {
        ALLOWED,
        COOLDOWN,
        HOURLY_LIMIT,
        UNAVAILABLE
    }

    public record ReservationResult(Status status, long retryAfterSeconds) {
        public boolean isAllowed() {
            return status == Status.ALLOWED;
        }
    }

    private final MongoTemplate mongoTemplate;
    private final OtpCryptoService otpCryptoService;

    @Autowired
    public OtpRateLimitService(
            @Autowired(required = false) MongoTemplate mongoTemplate,
            OtpCryptoService otpCryptoService
    ) {
        this.mongoTemplate = mongoTemplate;
        this.otpCryptoService = otpCryptoService;
    }

    /**
     * Atomically enforces cooldown + rolling-hour quota BEFORE sending an OTP email.
     * Failed deliveries stay counted because the slot is never rolled back.
     */
    public ReservationResult reserveOtpIssuance(OtpPurpose purpose, String normalizedIdentity, long nowMillis) {
        return reserveRollingSlot(purpose, normalizedIdentity, nowMillis, COOLDOWN_MILLIS, MAX_ISSUANCES_PER_HOUR);
    }

    /**
     * Atomically reserves a password-verification attempt slot (max 5 per rolling hour, no cooldown)
     * so concurrent wrong-password attempts cannot race past the limit.
     */
    public ReservationResult reserveEmailChangePasswordCheck(String ownerId, long nowMillis) {
        return reserveRollingSlot(
                OtpPurpose.EMAIL_CHANGE_PASSWORD_CHECK,
                ownerId,
                nowMillis,
                0L,
                MAX_PASSWORD_FAILURES_PER_HOUR
        );
    }

    public void resetEmailChangePasswordCheck(String ownerId) {
        if (mongoTemplate == null || otpCryptoService == null || ownerId == null || ownerId.isBlank()) {
            return;
        }
        try {
            String bucketId = otpCryptoService.computeRateLimitId(OtpPurpose.EMAIL_CHANGE_PASSWORD_CHECK, ownerId);
            mongoTemplate.remove(Query.query(Criteria.where("_id").is(bucketId)), COLLECTION_NAME);
        } catch (RuntimeException ex) {
            logger.warn("Unable to reset email-change password check bucket ({})", ex.getClass().getSimpleName());
        }
    }

    private ReservationResult reserveRollingSlot(
            OtpPurpose purpose,
            String normalizedIdentity,
            long nowMillis,
            long cooldownMillis,
            int maxPerWindow
    ) {
        if (mongoTemplate == null || otpCryptoService == null) {
            return new ReservationResult(Status.UNAVAILABLE, 60L);
        }
        if (normalizedIdentity == null || normalizedIdentity.isBlank()) {
            return new ReservationResult(Status.UNAVAILABLE, 60L);
        }
        String bucketId = otpCryptoService.computeRateLimitId(purpose, normalizedIdentity);
        long windowCutoff = nowMillis - ROLLING_WINDOW_MILLIS;
        long cooldownCutoff = nowMillis - cooldownMillis;

        try {
            ensureBucketDocumentExists(bucketId, nowMillis);

            MongoCollection<Document> collection = mongoTemplate.getCollection(COLLECTION_NAME);
            Document recentFilterExpr = new Document("$filter", new Document()
                    .append("input", new Document("$ifNull", List.of("$issuedAt", List.of())))
                    .append("as", "ts")
                    .append("cond", new Document("$gt", List.of("$$ts", windowCutoff))));

            Document query = new Document("_id", bucketId)
                    .append("$expr", new Document("$lt", List.of(
                            new Document("$size", recentFilterExpr),
                            maxPerWindow
                    )));
            if (cooldownMillis > 0L) {
                query.append("lastSentAt", new Document("$lte", cooldownCutoff));
            }

            List<Document> pipeline = List.of(
                    new Document("$set", new Document()
                            .append("issuedAt", new Document("$concatArrays", List.of(recentFilterExpr, List.of(nowMillis))))
                            .append("lastSentAt", nowMillis)
                            .append("expiresAt", new Date(nowMillis + ROLLING_WINDOW_MILLIS)))
            );

            Document updated = collection.findOneAndUpdate(
                    query,
                    pipeline,
                    new FindOneAndUpdateOptions().returnDocument(ReturnDocument.AFTER)
            );

            if (updated != null) {
                return new ReservationResult(Status.ALLOWED, 0L);
            }

            Document current = collection.find(new Document("_id", bucketId)).first();
            if (current == null) {
                return new ReservationResult(Status.UNAVAILABLE, 60L);
            }
            if (cooldownMillis > 0L) {
                long lastSentAt = readLong(current.get("lastSentAt"), 0L);
                long elapsed = nowMillis - lastSentAt;
                if (lastSentAt > 0L && elapsed < cooldownMillis) {
                    long retryAfter = Math.max(1L, (cooldownMillis - elapsed + 999L) / 1000L);
                    return new ReservationResult(Status.COOLDOWN, retryAfter);
                }
            }
            long retryAfter = computeHourlyRetryAfterSeconds(current.get("issuedAt"), windowCutoff, nowMillis);
            return new ReservationResult(Status.HOURLY_LIMIT, retryAfter);
        } catch (RuntimeException ex) {
            logger.error("Persistent OTP rate-limit check failed for purpose {} ({})",
                    purpose, ex.getClass().getSimpleName());
            return new ReservationResult(Status.UNAVAILABLE, 60L);
        }
    }

    private void ensureBucketDocumentExists(String bucketId, long nowMillis) {
        Query query = Query.query(Criteria.where("_id").is(bucketId));
        Update upsert = new Update()
                .setOnInsert("issuedAt", List.of())
                .setOnInsert("lastSentAt", 0L)
                .setOnInsert("expiresAt", new Date(nowMillis + ROLLING_WINDOW_MILLIS));
        int retries = 0;
        while (true) {
            try {
                mongoTemplate.findAndModify(
                        query,
                        upsert,
                        FindAndModifyOptions.options().upsert(true).returnNew(true),
                        Document.class,
                        COLLECTION_NAME
                );
                return;
            } catch (DuplicateKeyException ex) {
                if (++retries >= 3) {
                    throw ex;
                }
            }
        }
    }

    private static long computeHourlyRetryAfterSeconds(Object rawIssuedAt, long windowCutoff, long nowMillis) {
        if (!(rawIssuedAt instanceof List<?> list)) {
            return 60L;
        }
        long oldestInWindow = Long.MAX_VALUE;
        for (Object item : list) {
            long ts = readLong(item, 0L);
            if (ts > windowCutoff && ts < oldestInWindow) {
                oldestInWindow = ts;
            }
        }
        if (oldestInWindow == Long.MAX_VALUE) {
            return 60L;
        }
        long remaining = (oldestInWindow + ROLLING_WINDOW_MILLIS) - nowMillis;
        return Math.max(1L, (remaining + 999L) / 1000L);
    }

    private static long readLong(Object value, long fallback) {
        if (value instanceof Number n) {
            return n.longValue();
        }
        return fallback;
    }
}
