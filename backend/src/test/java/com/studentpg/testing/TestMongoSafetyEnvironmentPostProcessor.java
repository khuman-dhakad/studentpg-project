package com.studentpg.testing;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;

import java.util.Locale;
import java.util.Set;

/**
 * Fail-fast test safety guard that blocks any Spring test context from connecting
 * to a remote, Atlas, or production MongoDB cluster.
 */
public class TestMongoSafetyEnvironmentPostProcessor implements EnvironmentPostProcessor, Ordered {

    private static final Set<String> ALLOWED_LOOPBACK_HOSTS = Set.of("localhost", "127.0.0.1", "::1");

    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE;
    }

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        String configuredUri = environment.getProperty("spring.data.mongodb.uri");
        if (configuredUri != null && !configuredUri.isBlank()) {
            assertSafeTestMongoUri(configuredUri);
        }
        String rawMongoUri = environment.getProperty("MONGO_URI");
        if (rawMongoUri != null && !rawMongoUri.isBlank()) {
            assertSafeTestMongoUri(rawMongoUri);
        }
    }

    /**
     * Ensures a MongoDB connection URI targets only a local loopback test instance.
     * Never includes raw credentials in thrown exception messages.
     */
    public static void assertSafeTestMongoUri(String uri) {
        if (uri == null || uri.isBlank()) {
            throw new IllegalStateException("Test MongoDB URI must not be blank.");
        }

        String trimmed = uri.trim();
        String lower = trimmed.toLowerCase(Locale.ROOT);

        if (lower.startsWith("mongodb+srv://") || lower.contains(".mongodb.net")) {
            throw new IllegalStateException(
                    "Blocked attempt to connect test context to a non-local / Atlas MongoDB URI."
            );
        }

        if (!lower.startsWith("mongodb://")) {
            throw new IllegalStateException(
                    "Blocked unsupported test MongoDB scheme; only local mongodb:// URIs are allowed."
            );
        }

        String afterScheme = trimmed.substring("mongodb://".length());
        int slashIdx = afterScheme.indexOf('/');
        int queryIdx = afterScheme.indexOf('?');
        int endAuthorityIdx;
        if (slashIdx >= 0 && queryIdx >= 0) {
            endAuthorityIdx = Math.min(slashIdx, queryIdx);
        } else if (slashIdx >= 0) {
            endAuthorityIdx = slashIdx;
        } else if (queryIdx >= 0) {
            endAuthorityIdx = queryIdx;
        } else {
            endAuthorityIdx = afterScheme.length();
        }

        String authority = afterScheme.substring(0, endAuthorityIdx);
        int atIdx = authority.lastIndexOf('@');
        String hostsPart = atIdx >= 0 ? authority.substring(atIdx + 1) : authority;
        if (hostsPart.isBlank()) {
            throw new IllegalStateException("Blocked test MongoDB URI with empty host.");
        }

        for (String rawHostPort : hostsPart.split(",")) {
            String host = extractHost(rawHostPort.trim()).toLowerCase(Locale.ROOT);
            if (!ALLOWED_LOOPBACK_HOSTS.contains(host)) {
                throw new IllegalStateException(
                        "Blocked attempt to connect test context to non-loopback MongoDB host: " + host
                );
            }
        }
    }

    private static String extractHost(String hostPort) {
        if (hostPort.startsWith("[")) {
            int closeBracket = hostPort.indexOf(']');
            if (closeBracket > 1) {
                return hostPort.substring(1, closeBracket);
            }
        }
        int colonIdx = hostPort.lastIndexOf(':');
        if (colonIdx > 0) {
            return hostPort.substring(0, colonIdx);
        }
        return hostPort;
    }
}
