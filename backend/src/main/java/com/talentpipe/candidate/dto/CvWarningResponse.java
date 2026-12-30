package com.talentpipe.candidate.dto;

import com.talentpipe.candidate.entity.CvExtractionStatus;

/**
 * Warning returned to candidates and recruiters when fallback CV extraction still finds no
 * readable text (never treated or scored as an empty/0 CV).
 */
public record CvWarningResponse(String code, String label, String message) {

    public static final String UNSUPPORTED_CV_CODE = "UNSUPPORTED_CV";
    public static final String UNSUPPORTED_CV_LABEL = "Unsupported CV";

    private static final String CANDIDATE_MESSAGE =
            "We could not read text from this CV after fallback extraction. "
                    + "Please upload a text-based PDF or Word file so it can be screened accurately.";

    private static final String RECRUITER_MESSAGE =
            "No readable text was found in this CV after fallback extraction. "
                    + "This application was not scored and requires manual review.";

    public static boolean isUnsupported(CvExtractionStatus status) {
        return status == CvExtractionStatus.EMPTY_OR_SCANNED || status == CvExtractionStatus.FAILED;
    }

    public static CvWarningResponse forCandidate(CvExtractionStatus status) {
        return isUnsupported(status)
                ? new CvWarningResponse(UNSUPPORTED_CV_CODE, UNSUPPORTED_CV_LABEL, CANDIDATE_MESSAGE)
                : null;
    }

    public static CvWarningResponse forRecruiter(CvExtractionStatus status) {
        return isUnsupported(status)
                ? new CvWarningResponse(UNSUPPORTED_CV_CODE, UNSUPPORTED_CV_LABEL, RECRUITER_MESSAGE)
                : null;
    }
}
