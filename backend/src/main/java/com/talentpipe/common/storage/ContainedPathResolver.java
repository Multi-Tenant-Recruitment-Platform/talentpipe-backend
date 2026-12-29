package com.talentpipe.common.storage;

import com.talentpipe.common.exception.ResourceNotFoundException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;

/**
 * Enforces canonical path containment (Sonar S2083) and strict UUID media
 * filename validation before any local filesystem read, write, or delete.
 */
public final class ContainedPathResolver {

    private static final String NOT_FOUND_MESSAGE = "Media file not found";
    private static final Pattern SAFE_IMAGE_FILENAME = Pattern.compile(
            "^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\.(png|jpg|jpeg|webp)$");

    private ContainedPathResolver() {
    }

    public static Path resolveContained(Path baseDir, String... segments) {
        Path normalizedBase = baseDir.toAbsolutePath().normalize();
        Path resolved = normalizedBase;
        for (String segment : segments) {
            if (segment == null || segment.isBlank()) {
                throw new ResourceNotFoundException(NOT_FOUND_MESSAGE);
            }
            resolved = resolved.resolve(segment);
        }
        Path normalizedTarget = resolved.toAbsolutePath().normalize();
        if (!normalizedTarget.startsWith(normalizedBase)) {
            throw new ResourceNotFoundException(NOT_FOUND_MESSAGE);
        }
        return normalizedTarget;
    }

    public static Path resolvePublicImage(Path categoryDir, String filename) {
        if (!isSafePublicImageName(filename)) {
            throw new ResourceNotFoundException(NOT_FOUND_MESSAGE);
        }
        Path target = resolveContained(categoryDir, filename);
        if (Files.isSymbolicLink(target) || !Files.isRegularFile(target)) {
            throw new ResourceNotFoundException(NOT_FOUND_MESSAGE);
        }
        return target;
    }

    public static boolean isSafePublicImageName(String filename) {
        return filename != null && SAFE_IMAGE_FILENAME.matcher(filename).matches();
    }
}
