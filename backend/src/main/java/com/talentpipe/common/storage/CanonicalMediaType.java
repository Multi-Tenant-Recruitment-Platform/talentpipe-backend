package com.talentpipe.common.storage;

import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Canonical allowlist mapping verified MIME types to safe storage extensions.
 * Ensures stored file extensions and served Content-Type headers never come
 * from untrusted client filenames or headers.
 */
public enum CanonicalMediaType {

    PNG("image/png", ".png"),
    JPEG("image/jpeg", ".jpg"),
    WEBP("image/webp", ".webp"),
    PDF("application/pdf", ".pdf"),
    DOCX("application/vnd.openxmlformats-officedocument.wordprocessingml.document", ".docx");

    private static final Map<String, CanonicalMediaType> BY_EXTENSION = Map.of(
            ".png", PNG,
            ".jpg", JPEG,
            ".jpeg", JPEG,
            ".webp", WEBP,
            ".pdf", PDF,
            ".docx", DOCX);

    private static final Map<String, CanonicalMediaType> BY_MIME = Arrays.stream(values())
            .collect(Collectors.toUnmodifiableMap(CanonicalMediaType::mimeType, Function.identity()));

    private final String mimeType;
    private final String extension;

    CanonicalMediaType(String mimeType, String extension) {
        this.mimeType = mimeType;
        this.extension = extension;
    }

    public String mimeType() {
        return mimeType;
    }

    public String extension() {
        return extension;
    }

    public static Optional<CanonicalMediaType> fromMimeType(String rawMime) {
        if (rawMime == null || rawMime.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(BY_MIME.get(rawMime.trim().toLowerCase(Locale.ROOT)));
    }

    public static Optional<CanonicalMediaType> fromFilename(String filename) {
        if (filename == null || filename.isBlank()) {
            return Optional.empty();
        }
        String lower = filename.trim().toLowerCase(Locale.ROOT);
        int dot = lower.lastIndexOf('.');
        if (dot < 0) {
            return Optional.empty();
        }
        return Optional.ofNullable(BY_EXTENSION.get(lower.substring(dot)));
    }
}
