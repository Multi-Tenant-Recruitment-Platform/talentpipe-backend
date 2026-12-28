package com.talentpipe.tenant.controller;

import com.talentpipe.common.exception.ResourceNotFoundException;
import com.talentpipe.common.storage.StorageProperties;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.stream.Stream;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Controller for serving locally stored media files (logos and cover images).
 *
 * <p>Serves files stored by {@code LocalFileStorageService} under
 * {@code {uploadDir}/tenant/{tenantId}/{category}/{filename}}.</p>
 */
@RestController
@RequestMapping("/api/v1/public/media")
@ConditionalOnProperty(name = "talentpipe.storage.provider", havingValue = "local", matchIfMissing = true)
public class PublicMediaController {

    /**
     * Pictures only ever load through an img tag. Opened directly, a file runs
     * no script and loads nothing: an SVG stored before uploads were limited
     * to PNG, JPEG and WebP could otherwise act as this origin.
     */
    private static final String INERT = "default-src 'none'; style-src 'unsafe-inline'; sandbox";

    private final Path rootDir;

    public PublicMediaController(StorageProperties properties) {
        this.rootDir = Paths.get(properties.uploadDir()).toAbsolutePath().normalize();
    }

    @GetMapping("/{category}/{filename:.+}")
    public ResponseEntity<Resource> getMediaFile(
            @PathVariable String category,
            @PathVariable String filename) {
        Path categoryPath = rootDir.resolve("tenant");
        if (!Files.exists(categoryPath)) {
            throw new ResourceNotFoundException("Media directory not found");
        }

        try (Stream<Path> walker = Files.walk(categoryPath)) {
            Path matchedFile = walker
                    .filter(p -> Files.isRegularFile(p)
                            && p.getFileName().toString().equals(filename)
                            && p.getParent().getFileName().toString().equals(category))
                    .findFirst()
                    .orElseThrow(() -> new ResourceNotFoundException("Media file not found"));

            return toMediaResponse(matchedFile, "Could not read media file");
        } catch (IOException e) {
            throw new ResourceNotFoundException("Could not read media file");
        }
    }

    @GetMapping("/candidate/{candidateId}/photos/{filename:.+}")
    public ResponseEntity<Resource> getCandidatePhoto(
            @PathVariable String candidateId,
            @PathVariable String filename) {
        Path photoPath = rootDir.resolve("candidate")
                .resolve(candidateId)
                .resolve("photos")
                .resolve(filename);

        if (!Files.exists(photoPath) || !Files.isRegularFile(photoPath)) {
            throw new ResourceNotFoundException("Candidate photo not found");
        }

        return toMediaResponse(photoPath, "Could not read candidate photo");
    }

    private ResponseEntity<Resource> toMediaResponse(Path filePath, String notFoundMessage) {
        try {
            Resource resource = new FileSystemResource(filePath);
            String contentType = Files.probeContentType(filePath);
            if (contentType == null || !contentType.startsWith("image/")) {
                contentType = MediaType.APPLICATION_OCTET_STREAM_VALUE;
            }
            return ResponseEntity.ok()
                    .header(HttpHeaders.CONTENT_TYPE, contentType)
                    .header("Content-Security-Policy", INERT)
                    .header("X-Content-Type-Options", "nosniff")
                    .body(resource);
        } catch (IOException e) {
            throw new ResourceNotFoundException(notFoundMessage);
        }
    }
}
