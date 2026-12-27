package com.talentpipe.matching;

/**
 * Indicates why a company is authorized to view a CV's match against one of its vacancies.
 */
public enum CvMatchSource {

    APPLICANT,
    TALENT_POOL,
    BOTH;

    public static CvMatchSource fromFlags(boolean isApplicant, boolean isTalentPool) {
        if (isApplicant && isTalentPool) {
            return BOTH;
        }
        if (isApplicant) {
            return APPLICANT;
        }
        if (isTalentPool) {
            return TALENT_POOL;
        }
        throw new IllegalArgumentException("CV must be an applicant or opted into the talent pool");
    }
}
