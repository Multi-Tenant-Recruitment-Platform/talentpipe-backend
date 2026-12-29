package com.talentpipe.common.storage;

import com.talentpipe.common.exception.ResourceNotFoundException;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Local filesystem implementation of {@link FileStorageService}.
 * Enforces canonical path containment (Sonar S2083) and O(1) tenant-scoped
 * URL lookup without cross-tenant directory walks.
 */
public class LocalFileStorageService implements FileStorageService {

    private static final Logger log = LoggerFactory.getLogger(LocalFileStorageService.class);
    private static final String NAMESPACE_TENANT = "tenant";
    private static final String NAMESPACE_CANDIDATE = "candidate";
    private static final String PUBLIC_MEDIA_PREFIX = "/api/v1/public/media/";
    private static final String PUBLIC_TENANT_PREFIX = "/api/v1/public/media/tenant/";
    private static final String CANDIDATE_MEDIA_PREFIX = "/api/v1/public/media/candidate/";
    private static final Set<String> ALLOWED_TENANT_CATEGORIES = Set.of("logo", "cover");

    private final Path rootDir;

    public LocalFileStorageService(StorageProperties properties) {
        this.rootDir = Paths.get(properties.uploadDir()).toAbsolutePath().normalize();
        try {
            Files.createDirectories(rootDir);
        } catch (IOException e) {
            throw new UncheckedIOException("Could not create storage directory", e);
        }
    }

    @Override
    public String store(String namespace, UUID entityId, String category,
                        String filename, byte[] data, String mimeType) {
        String ext = FileStorageService.safeExtensionForMimeOrName(mimeType, filename);
        Path dir = ContainedPathResolver.resolveContained(rootDir, namespace, entityId.toString(), category);
        try {
            Files.createDirectories(dir);
            String storedName = UUID.randomUUID() + ext;
            Path target = ContainedPathResolver.resolveContained(dir, storedName);
            Files.write(target, data);
            log.debug("Stored file locally under {}/{}/{}", namespace, entityId, category);

            if (NAMESPACE_TENANT.equals(namespace)) {
                return PUBLIC_TENANT_PREFIX + entityId + "/" + category + "/" + storedName;
            }
            if (NAMESPACE_CANDIDATE.equals(namespace) && "photos".equals(category)) {
                return CANDIDATE_MEDIA_PREFIX + entityId + "/photos/" + storedName;
            }
            return namespace + "/" + entityId + "/" + category + "/" + storedName;
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to store file", e);
        }
    }

    @Override
    public byte[] load(String storedUrlOrKey) {
        if (storedUrlOrKey == null || storedUrlOrKey.isBlank()) {
            throw new IllegalArgumentException("Storage path or key cannot be blank");
        }
        Path targetPath = resolveStoredPath(storedUrlOrKey);
        if (Files.isSymbolicLink(targetPath) || !Files.exists(targetPath) || !Files.isRegularFile(targetPath)) {
            throw new ResourceNotFoundException("File not found at storage location");
        }
        try {
            return Files.readAllBytes(targetPath);
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to read file from storage", e);
        }
    }

    @Override
    public void delete(String storedUrl) {
        if (storedUrl == null || storedUrl.isBlank()) {
            return;
        }
        String path = stripOrigin(storedUrl);
        if (path.startsWith(PUBLIC_TENANT_PREFIX) || path.startsWith(CANDIDATE_MEDIA_PREFIX)) {
            deleteContained(path.substring(PUBLIC_MEDIA_PREFIX.length()));
            return;
        }
        if (!path.startsWith("/") && !storedUrl.contains("://")) {
            deleteContained(path);
        }
    }

    private Path resolveStoredPath(String storedUrlOrKey) {
        if (storedUrlOrKey.startsWith(PUBLIC_TENANT_PREFIX) || storedUrlOrKey.startsWith(CANDIDATE_MEDIA_PREFIX)) {
            String relative = storedUrlOrKey.substring(PUBLIC_MEDIA_PREFIX.length());
            return ContainedPathResolver.resolveContained(rootDir, relative.split("/"));
        }
        if (storedUrlOrKey.startsWith(PUBLIC_MEDIA_PREFIX)) {
            String[] parts = storedUrlOrKey.substring(PUBLIC_MEDIA_PREFIX.length()).split("/");
            if (parts.length == 2 && ALLOWED_TENANT_CATEGORIES.contains(parts[0])) {
                throw new ResourceNotFoundException("Legacy tenant media URL must include tenantId");
            }
            throw new ResourceNotFoundException("File not found at storage location");
        }
        return ContainedPathResolver.resolveContained(rootDir, storedUrlOrKey.split("/"));
    }

    private void deleteContained(String relativeKey) {
        try {
            Path target = ContainedPathResolver.resolveContained(rootDir, relativeKey.split("/"));
            if (!Files.isSymbolicLink(target)) {
                Files.deleteIfExists(target);
            }
        } catch (ResourceNotFoundException ex) {
            log.warn("Rejected unsafe local storage deletion path");
        } catch (IOException ex) {
            log.warn("Could not delete local file", ex);
        }
    }

    private static String stripOrigin(String storedUrl) {
        if (!storedUrl.contains("://")) {
            return storedUrl;
        }
        int pathStart = storedUrl.indexOf('/', storedUrl.indexOf("://") + 3);
        return pathStart >= 0 ? storedUrl.substring(pathStart) : "";
    }
}
