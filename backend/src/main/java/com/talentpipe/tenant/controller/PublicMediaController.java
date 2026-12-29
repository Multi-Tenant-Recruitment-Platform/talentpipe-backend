package com.talentpipe.tenant.controller;

import com.talentpipe.common.exception.ResourceNotFoundException;
import com.talentpipe.common.storage.CanonicalMediaType;
import com.talentpipe.common.storage.ContainedPathResolver;
import com.talentpipe.common.storage.StorageProperties;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Set;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Serves locally stored public raster images (dev/CI only) using O(1)
 * tenant-scoped canonical paths (Sonar S2083) and sandbox security headers.
 */
@RestController
@RequestMapping("/api/v1/public/media")
@ConditionalOnProperty(name = "talentpipe.storage.provider", havingValue = "local", matchIfMissing = true)
public class PublicMediaController {

    private static final Set<String> ALLOWED_TENANT_CATEGORIES = Set.of("logo", "cover");
    private static final String SANDBOX_CSP = "sandbox; default-src 'none'";
    private static final String NOT_FOUND = "Media file not found";

    private final Path rootDir;

    public PublicMediaController(StorageProperties properties) {
        this.rootDir = Paths.get(properties.uploadDir()).toAbsolutePath().normalize();
    }

    @GetMapping("/tenant/{tenantId}/{category}/{filename:.+}")
    public ResponseEntity<Resource> getTenantMedia(
            @PathVariable("tenantId") UUID tenantId,
            @PathVariable("category") String category,
            @PathVariable("filename") String filename) {
        if (!ALLOWED_TENANT_CATEGORIES.contains(category)) {
            throw new ResourceNotFoundException(NOT_FOUND);
        }
        Path categoryDir = ContainedPathResolver.resolveContained(rootDir, "tenant", tenantId.toString(), category);
        Path target = ContainedPathResolver.resolvePublicImage(categoryDir, filename);
        return toSafeImageResponse(target, filename);
    }

    @GetMapping("/candidate/{candidateId}/photos/{filename:.+}")
    public ResponseEntity<Resource> getCandidatePhoto(
            @PathVariable("candidateId") UUID candidateId,
            @PathVariable("filename") String filename) {
        Path photoDir = ContainedPathResolver.resolveContained(rootDir, "candidate", candidateId.toString(), "photos");
        Path target = ContainedPathResolver.resolvePublicImage(photoDir, filename);
        return toSafeImageResponse(target, filename);
    }

    private ResponseEntity<Resource> toSafeImageResponse(Path filePath, String filename) {
        CanonicalMediaType mediaType = CanonicalMediaType.fromFilename(filename)
                .filter(type -> type == CanonicalMediaType.PNG
                        || type == CanonicalMediaType.JPEG
                        || type == CanonicalMediaType.WEBP)
                .orElseThrow(() -> new ResourceNotFoundException(NOT_FOUND));
        Resource resource = new FileSystemResource(filePath);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(java.time.Duration.ofDays(1)).cachePublic())
                .header(HttpHeaders.CONTENT_TYPE, mediaType.mimeType())
                .header("X-Content-Type-Options", "nosniff")
                .header("Content-Security-Policy", SANDBOX_CSP)
                .body(resource);
    }
}
