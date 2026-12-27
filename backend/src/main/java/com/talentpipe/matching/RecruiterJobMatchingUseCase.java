package com.talentpipe.matching;

import com.talentpipe.job.service.VacancyViewer;
import com.talentpipe.matching.dto.CvJobMatchListResponse;
import com.talentpipe.matching.dto.CvJobMatchResponse;
import java.util.UUID;

/**
 * Recruiter-facing comparison contract authorized by {@link VacancyViewer}.
 */
public interface RecruiterJobMatchingUseCase {

    CvJobMatchListResponse rankCvs(VacancyViewer viewer, UUID jobId, int limit);

    CvJobMatchResponse compareCv(VacancyViewer viewer, UUID jobId, UUID cvId);
}
