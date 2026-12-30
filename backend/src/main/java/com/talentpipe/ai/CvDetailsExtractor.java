package com.talentpipe.ai;

/**
 * Port extracting separate structured CV fields from an uploaded PDF/DOCX file.
 * Inject via {@code ObjectProvider<CvDetailsExtractor>} and never call inside a DB transaction.
 */
public interface CvDetailsExtractor {

    ExtractedCvDetailsResult extractDetails(byte[] fileBytes, String filename, String mimeType);
}
