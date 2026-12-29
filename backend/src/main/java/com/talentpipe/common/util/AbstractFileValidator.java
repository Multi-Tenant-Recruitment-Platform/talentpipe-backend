package com.talentpipe.common.util;

import com.talentpipe.common.exception.InvalidUploadException;
import com.talentpipe.common.exception.UnsupportedMediaException;
import com.talentpipe.common.exception.UploadLimitExceededException;
import java.io.IOException;
import java.io.InputStream;
import java.util.Locale;
import java.util.Set;
import org.springframework.web.multipart.MultipartFile;

/**
 * Base template for validating uploaded files against size, MIME, extension,
 * filename safety, and subclass-specific binary content inspection rules.
 */
public abstract class AbstractFileValidator {

    private static final int MAX_FILENAME_LENGTH = 255;

    public final void validate(MultipartFile file) {
        ensureNotNullOrEmpty(file);
        ensureWithinSizeLimit(file);
        ensureSafeFilename(file);
        ensureAllowedMimeType(file);
        ensureAllowedExtension(file);
        validateCustom(file);
    }

    protected abstract long getMaxSizeBytes();

    protected abstract Set<String> getAllowedMimeTypes();

    protected abstract Set<String> getAllowedExtensions();

    protected abstract String getDescriptor();

    /** Hook for subclass-specific binary validation (magic bytes, structure, active content). */
    protected void validateCustom(MultipartFile file) {
        // default no-op
    }

    private void ensureNotNullOrEmpty(MultipartFile file) {
        if (file == null || file.isEmpty() || file.getSize() == 0) {
            throw new InvalidUploadException(getDescriptor() + " file is empty. Please select a valid file.");
        }
    }

    private void ensureWithinSizeLimit(MultipartFile file) {
        long maxSize = getMaxSizeBytes();
        if (file.getSize() > maxSize) {
            long maxMb = maxSize / (1024 * 1024);
            throw new UploadLimitExceededException(
                    getDescriptor() + " file exceeds the maximum limit of " + maxMb + " MB.");
        }
    }

    private void ensureSafeFilename(MultipartFile file) {
        String filename = file.getOriginalFilename();
        if (filename == null || filename.isBlank()) {
            throw new UnsupportedMediaException(
                    "Filename is required for " + getDescriptor().toLowerCase(Locale.ROOT) + " uploads.");
        }
        if (filename.length() > MAX_FILENAME_LENGTH
                || filename.contains("/")
                || filename.contains("\\")
                || filename.contains("..")
                || containsControlChars(filename)) {
            throw new InvalidUploadException("Invalid filename.");
        }
    }

    private void ensureAllowedMimeType(MultipartFile file) {
        String contentType = file.getContentType();
        Set<String> allowedTypes = getAllowedMimeTypes();
        // Allow empty MIME when extension and magic-byte inspection pass (e.g. DOCX on minimal OS installs).
        if (contentType != null && !contentType.isBlank()
                && !allowedTypes.contains(contentType.trim().toLowerCase(Locale.ROOT))) {
            throw new UnsupportedMediaException(
                    "Unsupported " + getDescriptor().toLowerCase(Locale.ROOT)
                            + " format. Allowed formats: " + String.join(", ", allowedTypes));
        }
    }

    private void ensureAllowedExtension(MultipartFile file) {
        String filename = file.getOriginalFilename();
        if (filename == null || !hasAllowedExtension(filename)) {
            throw new UnsupportedMediaException(
                    "Unsupported file extension for " + getDescriptor().toLowerCase(Locale.ROOT)
                            + ". Allowed extensions: " + String.join(", ", getAllowedExtensions()));
        }
    }

    private boolean hasAllowedExtension(String filename) {
        String lower = filename.trim().toLowerCase(Locale.ROOT);
        int dot = lower.lastIndexOf('.');
        if (dot <= 0) {
            return false;
        }
        return getAllowedExtensions().contains(lower.substring(dot));
    }

    protected byte[] readHeaderBytes(MultipartFile file, int count) {
        try (InputStream in = file.getInputStream()) {
            return in.readNBytes(count);
        } catch (IOException e) {
            throw new InvalidUploadException("Could not read " + getDescriptor() + " file header.");
        }
    }

    protected byte[] readAllBytes(MultipartFile file) {
        try {
            return file.getBytes();
        } catch (IOException e) {
            throw new InvalidUploadException("Could not read " + getDescriptor() + " file content.");
        }
    }

    protected static boolean matchesPrefix(byte[] data, byte[] prefix) {
        if (data == null || data.length < prefix.length) {
            return false;
        }
        for (int i = 0; i < prefix.length; i++) {
            if (data[i] != prefix[i]) {
                return false;
            }
        }
        return true;
    }

    protected static boolean matchesBytesAt(byte[] data, byte[] pattern, int offset) {
        if (data == null || data.length < offset + pattern.length) {
            return false;
        }
        for (int i = 0; i < pattern.length; i++) {
            if (data[offset + i] != pattern[i]) {
                return false;
            }
        }
        return true;
    }

    private static boolean containsControlChars(String value) {
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            if (ch < 0x20 || ch == 0x7F) {
                return true;
            }
        }
        return false;
    }
}
