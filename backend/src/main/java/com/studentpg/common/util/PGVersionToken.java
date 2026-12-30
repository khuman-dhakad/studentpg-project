package com.studentpg.common.util;

import com.fasterxml.jackson.databind.JsonNode;
import com.studentpg.common.exception.ConflictException;
import com.studentpg.modules.pg.entity.PG;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Update;

import java.util.regex.Pattern;

/**
 * Shared contract for client-supplied optimistic-lock versions on PG mutations.
 *
 * <p>Contract:
 * <ul>
 *   <li>Versioned PG documents use a non-negative integer version ("0", "1", ...).</li>
 *   <li>Legacy PG documents whose database {@code version} field is null or missing
 *       require the explicit sentinel token {@code "legacy"}.</li>
 *   <li>Omitted, null, or blank client versions are never treated as valid authorization
 *       and fail with HTTP 409 ({@link ConflictException}).</li>
 *   <li>Malformed, fractional, negative, or non-scalar values fail with HTTP 400
 *       ({@link IllegalArgumentException}).</li>
 * </ul>
 */
public final class PGVersionToken {

    public static final String LEGACY = "legacy";
    public static final String MISSING_VERSION_MESSAGE =
            "Listing version is required. Please refresh the listing and try again.";
    public static final String STALE_VERSION_MESSAGE =
            "This listing was updated by another request. Please refresh and try again.";
    public static final String INVALID_VERSION_MESSAGE =
            "Invalid listing version.";

    private static final Pattern STRICT_NON_NEGATIVE_LONG = Pattern.compile("^(0|[1-9][0-9]*)$");

    private PGVersionToken() {
    }

    public static final class Expectation {
        private final boolean legacy;
        private final Long version;

        private Expectation(boolean legacy, Long version) {
            this.legacy = legacy;
            this.version = version;
        }

        public static Expectation legacy() {
            return new Expectation(true, null);
        }

        public static Expectation numeric(long value) {
            if (value < 0) {
                throw new IllegalArgumentException(INVALID_VERSION_MESSAGE);
            }
            return new Expectation(false, value);
        }

        public boolean isLegacy() {
            return legacy;
        }

        public Long getVersion() {
            return version;
        }

        public boolean matches(Long dbVersion) {
            if (legacy) {
                return dbVersion == null;
            }
            return dbVersion != null && dbVersion.longValue() == version.longValue();
        }

        public Criteria toMongoCriteria() {
            if (legacy) {
                return Criteria.where("version").is(null);
            }
            return Criteria.where("version").is(version);
        }

        public Update applyNextVersion(Update update) {
            if (legacy) {
                // Safe first-write initialization for legacy documents lacking a numeric version.
                return update.set("version", 0L);
            }
            return update.inc("version", 1L);
        }

        @Override
        public String toString() {
            return legacy ? LEGACY : String.valueOf(version);
        }
    }

    public static Expectation parseRequired(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new ConflictException(MISSING_VERSION_MESSAGE);
        }
        String trimmed = raw.trim();
        if (LEGACY.equals(trimmed)) {
            return Expectation.legacy();
        }
        if (!STRICT_NON_NEGATIVE_LONG.matcher(trimmed).matches()) {
            throw new IllegalArgumentException(INVALID_VERSION_MESSAGE);
        }
        try {
            return Expectation.numeric(Long.parseLong(trimmed));
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException(INVALID_VERSION_MESSAGE);
        }
    }

    public static Expectation parseFromJson(JsonNode node) {
        if (node == null || node.isNull() || node.isMissingNode()) {
            throw new ConflictException(MISSING_VERSION_MESSAGE);
        }
        if (node.isIntegralNumber() && !node.isBoolean()) {
            if (!node.canConvertToLong()) {
                throw new IllegalArgumentException(INVALID_VERSION_MESSAGE);
            }
            long value = node.longValue();
            if (value < 0) {
                throw new IllegalArgumentException(INVALID_VERSION_MESSAGE);
            }
            return Expectation.numeric(value);
        }
        if (node.isTextual()) {
            return parseRequired(node.textValue());
        }
        throw new IllegalArgumentException(INVALID_VERSION_MESSAGE);
    }

    public static Expectation resolveForUpdate(String expectedVersionParam, Long bodyVersion) {
        if (expectedVersionParam != null) {
            Expectation fromParam = parseRequired(expectedVersionParam);
            if (bodyVersion != null) {
                if (bodyVersion < 0) {
                    throw new IllegalArgumentException(INVALID_VERSION_MESSAGE);
                }
                if (fromParam.isLegacy() || fromParam.getVersion().longValue() != bodyVersion.longValue()) {
                    throw new IllegalArgumentException("Conflicting listing version values in request.");
                }
            }
            return fromParam;
        }
        if (bodyVersion != null) {
            return Expectation.numeric(bodyVersion);
        }
        throw new ConflictException(MISSING_VERSION_MESSAGE);
    }

    public static void assertMatches(PG existing, Expectation expected) {
        if (expected == null) {
            throw new ConflictException(MISSING_VERSION_MESSAGE);
        }
        if (existing == null || !expected.matches(existing.getVersion())) {
            throw new ConflictException(STALE_VERSION_MESSAGE);
        }
    }
}
