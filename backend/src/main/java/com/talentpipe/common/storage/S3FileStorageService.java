package com.talentpipe.common.storage;

import com.talentpipe.common.exception.ResourceNotFoundException;
import java.net.URI;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

/**
 * AWS S3 implementation of {@link FileStorageService}.
 * Bucket remains completely private; public images are served through CloudFront OAC,
 * and CVs stay private for authenticated API access only.
 */
public class S3FileStorageService implements FileStorageService {

    private static final Logger log = LoggerFactory.getLogger(S3FileStorageService.class);

    private final S3Client s3;
    private final StorageProperties properties;

    public S3FileStorageService(S3Client s3, StorageProperties properties) {
        this.s3 = s3;
        this.properties = properties;
    }

    @Override
    public String store(String namespace, UUID entityId, String category,
                        String filename, byte[] data, String mimeType) {
        String ext = FileStorageService.safeExtensionForMimeOrName(mimeType, filename);
        String key = namespace + "/" + entityId + "/" + category + "/" + UUID.randomUUID() + ext;

        PutObjectRequest putRequest = PutObjectRequest.builder()
                .bucket(properties.s3Bucket())
                .key(key)
                .contentType(mimeType)
                .contentLength((long) data.length)
                .build();

        s3.putObject(putRequest, RequestBody.fromBytes(data));
        log.debug("Stored S3 object in namespace={} category={}", namespace, category);

        if ("cvs".equals(category)) {
            return key;
        }
        return buildPublicUrl(key);
    }

    @Override
    public byte[] load(String storedUrlOrKey) {
        if (storedUrlOrKey == null || storedUrlOrKey.isBlank()) {
            throw new IllegalArgumentException("Storage path or key cannot be blank");
        }
        String key = requireTrustedKey(storedUrlOrKey);
        try {
            GetObjectRequest getRequest = GetObjectRequest.builder()
                    .bucket(properties.s3Bucket())
                    .key(key)
                    .build();
            ResponseBytes<GetObjectResponse> response = s3.getObjectAsBytes(getRequest);
            return response.asByteArray();
        } catch (NoSuchKeyException e) {
            throw new ResourceNotFoundException("Stored file was not found");
        } catch (Exception e) {
            throw new IllegalStateException("Failed to load object from storage", e);
        }
    }

    @Override
    public void delete(String storedUrl) {
        if (storedUrl == null || storedUrl.isBlank()) {
            return;
        }
        String key = extractTrustedKey(storedUrl);
        if (key == null) {
            log.warn("Ignoring S3 delete request for untrusted URL");
            return;
        }
        try {
            s3.deleteObject(DeleteObjectRequest.builder()
                    .bucket(properties.s3Bucket())
                    .key(key)
                    .build());
        } catch (NoSuchKeyException e) {
            log.debug("S3 object already absent");
        }
    }

    private String buildPublicUrl(String key) {
        String cdn = properties.cdnBaseUrl();
        if (cdn != null && !cdn.isBlank()) {
            return cdn.stripTrailing().replaceAll("/$", "") + "/" + key;
        }
        return "https://" + properties.s3Bucket() + ".s3."
                + properties.s3Region() + ".amazonaws.com/" + key;
    }

    private String requireTrustedKey(String storedUrlOrKey) {
        String key = extractTrustedKey(storedUrlOrKey);
        if (key == null) {
            throw new ResourceNotFoundException("Stored file was not found");
        }
        return key;
    }

    private String extractTrustedKey(String urlOrKey) {
        if (!urlOrKey.startsWith("http://") && !urlOrKey.startsWith("https://")) {
            return isSafeObjectKey(urlOrKey) ? urlOrKey : null;
        }
        String cdn = properties.cdnBaseUrl();
        if (cdn != null && !cdn.isBlank()) {
            String normalizedCdn = cdn.stripTrailing().replaceAll("/$", "");
            if (urlOrKey.startsWith(normalizedCdn + "/")) {
                String candidate = urlOrKey.substring(normalizedCdn.length() + 1);
                return isSafeObjectKey(candidate) ? candidate : null;
            }
        }
        String bucketHost = properties.s3Bucket() + ".s3." + properties.s3Region() + ".amazonaws.com";
        try {
            URI uri = URI.create(urlOrKey);
            if (bucketHost.equalsIgnoreCase(uri.getHost()) && uri.getPath() != null && uri.getPath().startsWith("/")) {
                String candidate = uri.getPath().substring(1);
                return isSafeObjectKey(candidate) ? candidate : null;
            }
        } catch (IllegalArgumentException ignored) {
            return null;
        }
        return null;
    }

    private static boolean isSafeObjectKey(String key) {
        return !key.isBlank()
                && !key.contains("..")
                && !key.contains("\\")
                && (key.startsWith("tenant/") || key.startsWith("candidate/"));
    }
}
