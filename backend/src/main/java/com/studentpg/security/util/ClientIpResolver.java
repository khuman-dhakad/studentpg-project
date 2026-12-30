package com.studentpg.security.util;

import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;

/**
 * Resolves the client IP strictly without DNS lookups.
 *
 * Trust boundaries:
 * 1. Proxy-secret mode (Vercel -> Render): if X-Internal-Proxy-Secret matches the
 *    configured server-only secret (>= 32 bytes, constant-time compare), accept a
 *    single validated IPv4/IPv6 literal from X-Client-IP.
 * 2. Trusted-CIDR mode (Docker/Nginx -> Backend): if request.getRemoteAddr() matches
 *    an explicit non-wildcard CIDR in app.rate-limit.trusted-proxies, walk
 *    X-Forwarded-For right-to-left while hops remain trusted literals.
 * 3. Direct untrusted mode: ignore all forwarding headers and return remoteAddr.
 */
@Component
public class ClientIpResolver {

    private static final Logger logger = LoggerFactory.getLogger(ClientIpResolver.class);

    public static final String INTERNAL_PROXY_SECRET_HEADER = "X-Internal-Proxy-Secret";
    public static final String VERIFIED_CLIENT_IP_HEADER = "X-Client-IP";
    private static final int MIN_PROXY_SECRET_BYTES = 32;

    private final List<CidrBlock> trustedCidrs;
    private final byte[] internalProxySecretBytes;

    @Autowired
    public ClientIpResolver(
            @Value("${app.rate-limit.trusted-proxies:127.0.0.1/32,::1/128}") String trustedProxiesConfig,
            @Value("${app.proxy.internal-secret:}") String internalProxySecret
    ) {
        this.trustedCidrs = parseTrustedCidrs(trustedProxiesConfig);
        if (internalProxySecret != null && !internalProxySecret.isBlank()) {
            byte[] bytes = internalProxySecret.trim().getBytes(StandardCharsets.UTF_8);
            if (bytes.length < MIN_PROXY_SECRET_BYTES) {
                logger.warn("app.proxy.internal-secret is shorter than {} bytes and will not be trusted.", MIN_PROXY_SECRET_BYTES);
                this.internalProxySecretBytes = null;
            } else {
                this.internalProxySecretBytes = bytes;
            }
        } else {
            this.internalProxySecretBytes = null;
        }
    }

    public ClientIpResolver(String trustedProxiesConfig) {
        this(trustedProxiesConfig, "");
    }

    public String resolveClientIp(HttpServletRequest request) {
        String rawRemote = request.getRemoteAddr();
        ParsedIp remoteIp = parseIpLiteral(rawRemote);
        String fallbackRemote = remoteIp != null ? remoteIp.canonical() : "unknown";

        // 1. Check dedicated server-to-server proxy authentication header first.
        String providedSecret = getSingleHeaderValue(request, INTERNAL_PROXY_SECRET_HEADER);
        if (hasHeader(request, INTERNAL_PROXY_SECRET_HEADER)) {
            if (!isValidProxySecret(providedSecret)) {
                logger.warn("Rejected invalid or ambiguous {} header from {}", INTERNAL_PROXY_SECRET_HEADER, fallbackRemote);
                // Ignore all forwarding headers when proxy secret validation fails.
                return fallbackRemote;
            }
            String forwardedClientIp = getSingleHeaderValue(request, VERIFIED_CLIENT_IP_HEADER);
            if (forwardedClientIp == null || forwardedClientIp.contains(",")) {
                return fallbackRemote;
            }
            ParsedIp verifiedIp = parseIpLiteral(forwardedClientIp);
            return verifiedIp != null ? verifiedIp.canonical() : fallbackRemote;
        }

        // 2. Direct trusted-CIDR reverse proxy (e.g., Nginx in Docker Compose).
        if (remoteIp == null || !isTrustedCidr(remoteIp)) {
            return fallbackRemote;
        }

        // Ignore Forwarded and X-Real-IP; evaluate X-Forwarded-For right-to-left only.
        List<String> hops = new ArrayList<>();
        Enumeration<String> headers = request.getHeaders("X-Forwarded-For");
        if (headers != null) {
            for (String header : Collections.list(headers)) {
                if (header == null || header.isBlank()) {
                    continue;
                }
                for (String part : header.split(",", -1)) {
                    String candidate = part.trim();
                    if (!candidate.isEmpty()) {
                        hops.add(candidate);
                    }
                }
            }
        }

        if (hops.isEmpty()) {
            return fallbackRemote;
        }

        for (int i = hops.size() - 1; i >= 0; i--) {
            ParsedIp hopIp = parseIpLiteral(hops.get(i));
            if (hopIp == null) {
                // Fail closed on malformed/hostname hops rather than trusting arbitrary values.
                return fallbackRemote;
            }
            if (!isTrustedCidr(hopIp)) {
                return hopIp.canonical();
            }
        }

        ParsedIp leftMost = parseIpLiteral(hops.get(0));
        return leftMost != null ? leftMost.canonical() : fallbackRemote;
    }

    public boolean isValidProxySecret(String provided) {
        if (internalProxySecretBytes == null || provided == null || provided.isBlank()) {
            return false;
        }
        byte[] candidate = provided.trim().getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(internalProxySecretBytes, candidate);
    }

    public boolean isTrustedProxy(String ipLiteral) {
        ParsedIp parsed = parseIpLiteral(ipLiteral);
        return parsed != null && isTrustedCidr(parsed);
    }

    private boolean isTrustedCidr(ParsedIp ip) {
        for (CidrBlock block : trustedCidrs) {
            if (block.matches(ip)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasHeader(HttpServletRequest request, String name) {
        Enumeration<String> values = request.getHeaders(name);
        return values != null && values.hasMoreElements();
    }

    private static String getSingleHeaderValue(HttpServletRequest request, String name) {
        Enumeration<String> values = request.getHeaders(name);
        if (values == null || !values.hasMoreElements()) {
            return null;
        }
        String first = values.nextElement();
        if (values.hasMoreElements()) {
            // Reject ambiguous duplicate headers.
            return null;
        }
        return first == null ? null : first.trim();
    }

    private static List<CidrBlock> parseTrustedCidrs(String config) {
        if (config == null || config.isBlank()) {
            return List.of();
        }
        List<CidrBlock> blocks = new ArrayList<>();
        for (String raw : config.split(",")) {
            String entry = raw.trim();
            if (entry.isEmpty()) {
                continue;
            }
            String ipPart = entry;
            int prefixLen = -1;
            int slash = entry.indexOf('/');
            if (slash >= 0) {
                if (entry.indexOf('/', slash + 1) >= 0) {
                    logger.warn("Ignoring malformed trusted proxy CIDR entry.");
                    continue;
                }
                ipPart = entry.substring(0, slash).trim();
                try {
                    prefixLen = Integer.parseInt(entry.substring(slash + 1).trim());
                } catch (NumberFormatException ex) {
                    logger.warn("Ignoring trusted proxy entry with non-numeric prefix length.");
                    continue;
                }
            }
            ParsedIp parsed = parseIpLiteral(ipPart);
            if (parsed == null) {
                logger.warn("Ignoring non-literal trusted proxy entry (DNS hostnames are disallowed).");
                continue;
            }
            int maxBits = parsed.bytes().length * 8;
            if (prefixLen == -1) {
                prefixLen = maxBits;
            }
            if (prefixLen <= 0 || prefixLen > maxBits) {
                logger.warn("Ignoring overly broad or invalid trusted proxy CIDR prefix /{}", prefixLen);
                continue;
            }
            blocks.add(new CidrBlock(parsed.bytes(), prefixLen));
        }
        return List.copyOf(blocks);
    }

    /**
     * Pure-Java strict IPv4/IPv6 literal parser (zero DNS resolution).
     */
    public static ParsedIp parseIpLiteral(String raw) {
        if (raw == null) {
            return null;
        }
        String s = raw.trim();
        if (s.isEmpty() || s.length() > 64) {
            return null;
        }
        if (s.startsWith("[") && s.endsWith("]")) {
            s = s.substring(1, s.length() - 1);
        }
        int zoneIdx = s.indexOf('%');
        if (zoneIdx >= 0) {
            if (!s.contains(":")) {
                return null;
            }
            s = s.substring(0, zoneIdx);
        }

        if (s.indexOf(':') < 0) {
            byte[] v4 = parseIpv4Bytes(s);
            if (v4 == null) {
                return null;
            }
            return new ParsedIp(v4, formatIpv4(v4));
        }

        byte[] v6 = parseIpv6Bytes(s);
        if (v6 == null) {
            return null;
        }
        // Normalize IPv4-mapped IPv6 (::ffff:a.b.c.d) to IPv4 canonical form.
        if (isIpv4Mapped(v6)) {
            byte[] v4 = new byte[4];
            System.arraycopy(v6, 12, v4, 0, 4);
            return new ParsedIp(v4, formatIpv4(v4));
        }
        return new ParsedIp(v6, formatIpv6(v6));
    }

    private static byte[] parseIpv4Bytes(String s) {
        String[] parts = s.split("\\.", -1);
        if (parts.length != 4) {
            return null;
        }
        byte[] out = new byte[4];
        for (int i = 0; i < 4; i++) {
            String part = parts[i];
            if (part.isEmpty() || part.length() > 3) {
                return null;
            }
            if (part.length() > 1 && part.charAt(0) == '0') {
                return null;
            }
            int value = 0;
            for (int j = 0; j < part.length(); j++) {
                char ch = part.charAt(j);
                if (ch < '0' || ch > '9') {
                    return null;
                }
                value = value * 10 + (ch - '0');
            }
            if (value > 255) {
                return null;
            }
            out[i] = (byte) value;
        }
        return out;
    }

    private static byte[] parseIpv6Bytes(String s) {
        int doubleColon = s.indexOf("::");
        if (doubleColon >= 0 && s.indexOf("::", doubleColon + 2) >= 0) {
            return null;
        }

        String leftPart = doubleColon >= 0 ? s.substring(0, doubleColon) : s;
        String rightPart = doubleColon >= 0 ? s.substring(doubleColon + 2) : "";

        List<Integer> leftGroups = parseIpv6Groups(leftPart, doubleColon < 0);
        if (leftGroups == null) {
            return null;
        }
        List<Integer> rightGroups = doubleColon >= 0 ? parseIpv6Groups(rightPart, true) : List.of();
        if (rightGroups == null) {
            return null;
        }

        int total = leftGroups.size() + rightGroups.size();
        if (doubleColon >= 0) {
            if (total >= 8) {
                return null;
            }
        } else if (total != 8) {
            return null;
        }

        byte[] out = new byte[16];
        int idx = 0;
        for (int g : leftGroups) {
            out[idx++] = (byte) ((g >> 8) & 0xFF);
            out[idx++] = (byte) (g & 0xFF);
        }
        int missing = 8 - total;
        idx += missing * 2;
        for (int g : rightGroups) {
            out[idx++] = (byte) ((g >> 8) & 0xFF);
            out[idx++] = (byte) (g & 0xFF);
        }
        return out;
    }

    private static List<Integer> parseIpv6Groups(String part, boolean allowTrailingIpv4) {
        if (part.isEmpty()) {
            return List.of();
        }
        String[] tokens = part.split(":", -1);
        List<Integer> groups = new ArrayList<>();
        for (int i = 0; i < tokens.length; i++) {
            String tok = tokens[i];
            if (tok.isEmpty()) {
                return null;
            }
            if (tok.indexOf('.') >= 0) {
                if (!allowTrailingIpv4 || i != tokens.length - 1) {
                    return null;
                }
                byte[] v4 = parseIpv4Bytes(tok);
                if (v4 == null) {
                    return null;
                }
                groups.add(((v4[0] & 0xFF) << 8) | (v4[1] & 0xFF));
                groups.add(((v4[2] & 0xFF) << 8) | (v4[3] & 0xFF));
            } else {
                if (tok.length() > 4) {
                    return null;
                }
                int val = 0;
                for (int j = 0; j < tok.length(); j++) {
                    int digit = Character.digit(tok.charAt(j), 16);
                    if (digit < 0) {
                        return null;
                    }
                    val = (val << 4) | digit;
                }
                groups.add(val);
            }
        }
        return groups;
    }

    private static boolean isIpv4Mapped(byte[] v6) {
        for (int i = 0; i < 10; i++) {
            if (v6[i] != 0) {
                return false;
            }
        }
        return (v6[10] & 0xFF) == 0xFF && (v6[11] & 0xFF) == 0xFF;
    }

    private static String formatIpv4(byte[] b) {
        return (b[0] & 0xFF) + "." + (b[1] & 0xFF) + "." + (b[2] & 0xFF) + "." + (b[3] & 0xFF);
    }

    private static String formatIpv6(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 16; i += 2) {
            if (i > 0) {
                sb.append(':');
            }
            int g = ((b[i] & 0xFF) << 8) | (b[i + 1] & 0xFF);
            sb.append(Integer.toHexString(g));
        }
        return sb.toString();
    }

    public record ParsedIp(byte[] bytes, String canonical) {}

    private record CidrBlock(byte[] networkBytes, int prefixLen) {
        boolean matches(ParsedIp ip) {
            if (ip.bytes().length != networkBytes.length) {
                return false;
            }
            int fullBytes = prefixLen / 8;
            int remainingBits = prefixLen % 8;
            for (int i = 0; i < fullBytes; i++) {
                if (ip.bytes()[i] != networkBytes[i]) {
                    return false;
                }
            }
            if (remainingBits > 0) {
                int mask = (0xFF << (8 - remainingBits)) & 0xFF;
                return (ip.bytes()[fullBytes] & mask) == (networkBytes[fullBytes] & mask);
            }
            return true;
        }
    }
}
