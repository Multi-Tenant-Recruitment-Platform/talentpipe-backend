package com.talentpipe.candidate.validator;

import com.talentpipe.common.storage.StorageProperties;
import com.talentpipe.common.util.AbstractFileValidator;
import com.talentpipe.common.util.RasterImageInspector;
import java.util.Set;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

/**
 * Validates candidate profile photo uploads (PNG, JPEG, WebP; max 2 MB) using
 * {@link RasterImageInspector}. SVG is intentionally blocked to prevent stored XSS.
 */
@Component
public class CandidatePhotoValidator extends AbstractFileValidator {

    private static final Set<String> ALLOWED_MIME_TYPES = Set.of(
            "image/png",
            "image/jpeg",
            "image/webp"
    );

    private static final Set<String> ALLOWED_EXTENSIONS = Set.of(".png", ".jpg", ".jpeg", ".webp");

    private final StorageProperties storageProperties;
    private final RasterImageInspector imageInspector = new RasterImageInspector();

    public CandidatePhotoValidator(StorageProperties storageProperties) {
        this.storageProperties = storageProperties;
    }

    @Override
    protected long getMaxSizeBytes() {
        return storageProperties.maxPhotoBytes();
    }

    @Override
    protected Set<String> getAllowedMimeTypes() {
        return ALLOWED_MIME_TYPES;
    }

    @Override
    protected Set<String> getAllowedExtensions() {
        return ALLOWED_EXTENSIONS;
    }

    @Override
    protected String getDescriptor() {
        return "Photo";
    }

    @Override
    protected void validateCustom(MultipartFile file) {
        imageInspector.inspect(readAllBytes(file), file.getOriginalFilename());
    }
}
