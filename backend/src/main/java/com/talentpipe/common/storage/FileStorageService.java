package com.talentpipe.common.storage;

import java.util.UUID;

/**
 * Abstraction over the file storage backend.
 */
public interface FileStorageService {

    default String store(UUID tenantId, String category, String filename, byte[] data, String mimeType) {
        return store("tenant", tenantId, category, filename, data, mimeType);
    }

    /**
     * Derives a safe lowercase extension strictly from the allowlisted
     * {@link CanonicalMediaType} — never from raw caller filenames.
     */
    static String extractExtension(String filename) {
        return CanonicalMediaType.fromFilename(filename)
                .map(CanonicalMediaType::extension)
                .orElse("");
    }

    static String safeExtensionForMimeOrName(String mimeType, String filename) {
        return CanonicalMediaType.fromMimeType(mimeType)
                .or(() -> CanonicalMediaType.fromFilename(filename))
                .map(CanonicalMediaType::extension)
                .orElse("");
    }

    String store(String namespace, UUID entityId, String category, String filename, byte[] data, String mimeType);

    byte[] load(String storedUrlOrKey);

    void delete(String storedUrl);
}
