package com.talentpipe.candidate.validator;

import com.talentpipe.common.storage.StorageProperties;
import com.talentpipe.common.util.AbstractFileValidator;
import com.talentpipe.common.util.DocxArchiveInspector;
import com.talentpipe.common.util.PdfDocumentInspector;
import java.util.Locale;
import java.util.Set;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

/**
 * Validates candidate CV uploads (PDF, DOCX; max 5 MB) using deep binary
 * content inspection (active PDF markers, OOXML structure, streamed ZIP limits).
 */
@Component
public class CandidateCvValidator extends AbstractFileValidator {

    private static final Set<String> ALLOWED_MIME_TYPES = Set.of(
            "application/pdf",
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
    );

    private static final Set<String> ALLOWED_EXTENSIONS = Set.of(".pdf", ".docx");

    private final StorageProperties storageProperties;

    public CandidateCvValidator(StorageProperties storageProperties) {
        this.storageProperties = storageProperties;
    }

    @Override
    protected long getMaxSizeBytes() {
        return storageProperties.maxCvBytes();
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
        return "CV";
    }

    @Override
    protected void validateCustom(MultipartFile file) {
        String filename = file.getOriginalFilename();
        if (filename == null) {
            return;
        }
        String lower = filename.trim().toLowerCase(Locale.ROOT);
        byte[] content = readAllBytes(file);
        if (lower.endsWith(".pdf")) {
            PdfDocumentInspector.verify(content);
        } else if (lower.endsWith(".docx")) {
            DocxArchiveInspector.verify(content);
        }
    }
}
