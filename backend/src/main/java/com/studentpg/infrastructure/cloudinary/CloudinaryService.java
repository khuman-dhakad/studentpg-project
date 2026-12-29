package com.studentpg.infrastructure.cloudinary;

import com.cloudinary.Cloudinary;
import com.cloudinary.utils.ObjectUtils;
import com.studentpg.modules.pg.entity.PGImage;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Service
public class CloudinaryService {
    private static final int CONNECT_TIMEOUT_MILLIS = 5_000;
    private static final int READ_TIMEOUT_MILLIS = 10_000;
    private static final String VERIFICATION_FOLDER_PREFIX = "studentpg/owner-verifications/";
    private static final Pattern SAFE_VERIFICATION_PUBLIC_ID_PATTERN =
            Pattern.compile("^studentpg/owner-verifications/[A-Za-z0-9_.-]{1,180}$");
    private static final Pattern GENERATED_VERIFICATION_PUBLIC_ID_PATTERN =
            Pattern.compile("^studentpg/owner-verifications/[A-Za-z0-9_-]{1,180}$");
    private static final Set<String> SUPPORTED_VERIFICATION_CONTENT_TYPES =
            Set.of("application/pdf", "image/jpeg", "image/png");
    private static final Set<String> SUPPORTED_VERIFICATION_RESOURCE_TYPES =
            Set.of("image", "raw");
    private static final Set<String> SUPPORTED_PG_IMAGE_FORMATS =
            Set.of("jpg", "jpeg", "png", "webp", "gif");

    public record UploadedPgImage(String publicId, String url, String format, String resourceType) {}

    private final Cloudinary cloudinary;
    private final RestTemplate restTemplate;
    private static final Logger logger = LoggerFactory.getLogger(CloudinaryService.class);

    @Autowired
    public CloudinaryService(Cloudinary cloudinary, @Autowired(required = false) RestTemplate restTemplate) {
        this.cloudinary = cloudinary;
        this.restTemplate = (restTemplate != null) ? restTemplate : createBoundedRestTemplate();
    }

    public CloudinaryService(Cloudinary cloudinary) {
        this(cloudinary, createBoundedRestTemplate());
    }

    private static RestTemplate createBoundedRestTemplate() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(CONNECT_TIMEOUT_MILLIS);
        factory.setReadTimeout(READ_TIMEOUT_MILLIS);
        return new RestTemplate(factory);
    }

    public String getCloudName() {
        if (cloudinary == null || cloudinary.config == null) {
            return null;
        }
        return cloudinary.config.cloudName;
    }

    public PGImage uploadImage(MultipartFile image) throws IOException {
        UploadedPgImage uploaded = uploadImageWithMetadata(image);
        return new PGImage(uploaded.publicId(), uploaded.url());
    }

    public UploadedPgImage uploadImageWithMetadata(MultipartFile image) throws IOException {
        Map<?, ?> uploadResult = cloudinary.uploader().upload(
                image.getBytes(), ObjectUtils.asMap(
                        "folder", "studentpg",
                        "resource_type", "image"
                ));
        if (uploadResult == null) {
            throw new IOException("Unexpected empty image storage response.");
        }

        Object rawPublicId = uploadResult.get("public_id");
        Object rawUrl = uploadResult.get("secure_url");
        Object rawFormat = uploadResult.get("format");
        Object rawResourceType = uploadResult.get("resource_type");

        String publicId = rawPublicId != null ? rawPublicId.toString() : null;
        String url = rawUrl != null ? rawUrl.toString() : null;
        String format = rawFormat != null ? rawFormat.toString().trim().toLowerCase(Locale.ROOT) : null;
        String resourceType = rawResourceType != null ? rawResourceType.toString().trim().toLowerCase(Locale.ROOT) : null;
        String cloudName = getCloudName();

        if (!"image".equals(resourceType)
                || format == null || !SUPPORTED_PG_IMAGE_FORMATS.contains(format)
                || !com.studentpg.modules.pg.service.PGService.isSafePgAssetPublicId(publicId)
                || !com.studentpg.modules.pg.service.PGService.isValidPgImageUrlForFormat(publicId, url, format, cloudName)) {
            throw new IOException("Unexpected image storage response.");
        }

        return new UploadedPgImage(publicId, url, format, resourceType);
    }

    public PGImage uploadIssueImage(MultipartFile image) throws IOException {
        Map<?, ?> uploadResult = cloudinary.uploader().upload(
                image.getBytes(), ObjectUtils.asMap(
                        "folder", "studentpg/issue-reports",
                        "resource_type", "image"
                ));

        String publicId = uploadResult.get("public_id").toString();
        String url = uploadResult.get("secure_url").toString();
        return new PGImage(publicId, url);
    }

    public Map<String, String> uploadProfileImage(MultipartFile image) throws IOException {
        Map<?, ?> uploadResult = cloudinary.uploader().upload(
                image.getBytes(),
                ObjectUtils.asMap(
                        "folder", "studentpg/owners",
                        "resource_type", "image"
                ));

        Map<String, String> response = new HashMap<>();
        response.put("publicId", uploadResult.get("public_id").toString());
        response.put("url", uploadResult.get("secure_url").toString());
        return response;
    }

    public Map<String, String> uploadVerificationDocumentBytes(byte[] bytes, String filename, String contentType) throws IOException {
        if (bytes == null || bytes.length == 0) {
            throw new IllegalArgumentException("Verification document content is required.");
        }
        String normalizedContentType = contentType == null ? "" : contentType.trim().toLowerCase(Locale.ROOT);
        if (!SUPPORTED_VERIFICATION_CONTENT_TYPES.contains(normalizedContentType)) {
            throw new IllegalArgumentException("Only PDF, JPG, and PNG documents are supported.");
        }
        String uniquePublicId = VERIFICATION_FOLDER_PREFIX + UUID.randomUUID();
        String requestedResourceType = "application/pdf".equals(normalizedContentType) ? "auto" : "image";
        Map<?, ?> uploadResult = cloudinary.uploader().upload(
                bytes,
                ObjectUtils.asMap(
                        "public_id", uniquePublicId,
                        "overwrite", false,
                        "unique_filename", false,
                        "type", "authenticated",
                        "resource_type", requestedResourceType
                )
        );

        Object rawPublicId = uploadResult != null ? uploadResult.get("public_id") : null;
        String storedPublicId = rawPublicId != null ? rawPublicId.toString() : null;
        if (storedPublicId == null || !GENERATED_VERIFICATION_PUBLIC_ID_PATTERN.matcher(storedPublicId).matches()) {
            throw new IOException("Unexpected verification document identifier returned by storage.");
        }
        Object rawResourceType = uploadResult.get("resource_type");
        if (rawResourceType == null) {
            throw new IOException("Missing verification document resource type from storage.");
        }
        String storedResourceType = rawResourceType.toString().trim().toLowerCase(Locale.ROOT);
        if (!SUPPORTED_VERIFICATION_RESOURCE_TYPES.contains(storedResourceType)) {
            throw new IOException("Unsupported verification document resource type returned by storage.");
        }

        Map<String, String> response = new HashMap<>();
        response.put("publicId", storedPublicId);
        response.put("format", uploadResult.get("format") != null ? uploadResult.get("format").toString() : "");
        response.put("resourceType", storedResourceType);
        return response;
    }

    public Map<String, String> uploadVerificationDocument(MultipartFile document) throws IOException {
        return uploadVerificationDocumentBytes(document.getBytes(), document.getOriginalFilename(), document.getContentType());
    }

    public void deleteVerificationDocument(String publicId) throws IOException {
        deleteVerificationDocument(publicId, null);
    }

    public void deleteVerificationDocument(String publicId, String resourceType) throws IOException {
        if (!isSafeVerificationPublicId(publicId)) {
            throw new IllegalArgumentException("Invalid verification document identifier.");
        }
        String resolvedResourceType = normalizeVerificationResourceType(resourceType);
        Map<?, ?> result = cloudinary.uploader().destroy(
                publicId,
                ObjectUtils.asMap(
                        "type", "authenticated",
                        "resource_type", resolvedResourceType,
                        "invalidate", true
                )
        );
        String status = (result != null && result.get("result") != null) ? result.get("result").toString() : "unknown";
        if ("ok".equalsIgnoreCase(status)) {
            logger.info("Cloudinary authenticated verification document deleted (resourceType={})", resolvedResourceType);
        } else {
            logger.warn("Cloudinary authenticated verification document deletion returned status={} (resourceType={})",
                    status, resolvedResourceType);
        }
    }

    private boolean isSafeVerificationPublicId(String publicId) {
        if (publicId == null || publicId.isBlank() || publicId.length() > 200) {
            return false;
        }
        return !publicId.contains("..") && SAFE_VERIFICATION_PUBLIC_ID_PATTERN.matcher(publicId).matches();
    }

    private String normalizeVerificationResourceType(String resourceType) {
        if (resourceType == null || resourceType.isBlank()) {
            // Preserve legacy documents uploaded before resourceType metadata was persisted.
            return "image";
        }
        String normalized = resourceType.trim().toLowerCase(Locale.ROOT);
        if (SUPPORTED_VERIFICATION_RESOURCE_TYPES.contains(normalized)) {
            return normalized;
        }
        throw new IllegalArgumentException("Unsupported verification document resource type.");
    }

    public byte[] downloadVerificationDocument(String publicId, String format, String resourceType) throws IOException {
        if (publicId == null || publicId.isBlank()) {
            return null;
        }
        if (!isSafeVerificationPublicId(publicId)) {
            throw new IllegalArgumentException("Invalid verification document identifier.");
        }
        long expiresAt = (System.currentTimeMillis() / 1000L) + 300L;
        String resType = normalizeVerificationResourceType(resourceType);
        String signedUrl;
        try {
            signedUrl = cloudinary.privateDownload(publicId, format != null ? format : "", ObjectUtils.asMap(
                    "resource_type", resType,
                    "type", "authenticated",
                    "expires_at", expiresAt
            ));
        } catch (Exception ex) {
            logger.error("Failed to generate short-lived verification download URL ({})", ex.getClass().getSimpleName());
            throw new IOException("Unable to generate secure verification document download URL.");
        }

        if (signedUrl == null || signedUrl.isBlank()) {
            throw new IOException("Unable to generate secure verification document download URL.");
        }

        try {
            return restTemplate.getForObject(signedUrl, byte[].class);
        } catch (Exception ex) {
            logger.error("Failed to download authenticated verification document ({})", ex.getClass().getSimpleName());
            throw new IOException("Failed to download verification document.");
        }
    }

    public String generateShortLivedVerificationDocumentUrl(String publicId, String format, String resourceType, int expirySeconds) {
        if (publicId == null || publicId.isBlank()) {
            return null;
        }
        if (!isSafeVerificationPublicId(publicId)) {
            throw new IllegalArgumentException("Invalid verification document identifier.");
        }
        if (expirySeconds <= 0 || expirySeconds > 900) {
            throw new IllegalArgumentException("Expiry must be between 1 and 900 seconds.");
        }
        long expiresAt = (System.currentTimeMillis() / 1000L) + expirySeconds;
        String resType = normalizeVerificationResourceType(resourceType);
        try {
            String url = cloudinary.privateDownload(publicId, format != null ? format : "", ObjectUtils.asMap(
                    "resource_type", resType,
                    "type", "authenticated",
                    "expires_at", expiresAt
            ));
            if (url == null || url.isBlank()) {
                throw new IllegalStateException("Unable to generate short-lived verification document URL.");
            }
            return url;
        } catch (Exception ex) {
            logger.error("Failed to generate short-lived verification URL ({})", ex.getClass().getSimpleName());
            throw new IllegalStateException("Unable to generate short-lived verification document URL.");
        }
    }

    public void deleteImage(String publicId) throws IOException {
        if (publicId == null || publicId.isBlank()) {
            throw new IllegalArgumentException("Public ID is required.");
        }
        Map<?, ?> result = cloudinary.uploader().destroy(
                publicId,
                ObjectUtils.asMap(
                        "resource_type", "image"
                )
        );
        logger.info("Cloudinary image deletion requested");
        logger.debug("Cloudinary delete result: {}", result != null ? result.get("result") : null);
    }
}
