package com.talentpipe.matching.controller;

import static com.talentpipe.testsupport.WebMvcSecurityTestConfig.asMemberWith;
import static com.talentpipe.testsupport.WebMvcSecurityTestConfig.asUser;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.talentpipe.common.exception.BusinessRuleException;
import com.talentpipe.common.exception.ResourceNotFoundException;
import com.talentpipe.job.service.VacancyViewer;
import com.talentpipe.matching.CvMatchSource;
import com.talentpipe.matching.RecruiterJobMatchingUseCase;
import com.talentpipe.matching.dto.CvJobMatchListResponse;
import com.talentpipe.matching.dto.CvJobMatchResponse;
import com.talentpipe.security.Permission;
import com.talentpipe.testsupport.WebMvcSecurityTestConfig;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(JobCvMatchController.class)
@Import(WebMvcSecurityTestConfig.class)
class JobCvMatchControllerTest {

    private static final UUID TENANT_ID = UUID.randomUUID();
    private static final UUID USER_ID = UUID.randomUUID();
    private static final UUID JOB_ID = UUID.randomUUID();
    private static final UUID CV_ID = UUID.randomUUID();
    private static final UUID CANDIDATE_ID = UUID.randomUUID();
    private static final VacancyViewer VIEWER = new VacancyViewer(TENANT_ID, USER_ID, true);

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private RecruiterJobMatchingUseCase matchingUseCase;

    @Test
    void rankCvs_returnsMatchesForAuthorizedCompanyMember() throws Exception {
        CvJobMatchResponse match = new CvJobMatchResponse(
                JOB_ID, CV_ID, CANDIDATE_ID, 0.92, "gemini-embedding-001", CvMatchSource.BOTH);
        when(matchingUseCase.rankCvs(VIEWER, JOB_ID, 10))
                .thenReturn(new CvJobMatchListResponse(JOB_ID, List.of(match)));

        mvc.perform(get("/api/v1/jobs/{jobId}/cv-matches", JOB_ID)
                        .param("limit", "10")
                        .with(asMemberWith(USER_ID, TENANT_ID, Permission.APPLICATIONS_VIEW_ALL)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.jobId").value(JOB_ID.toString()))
                .andExpect(jsonPath("$.matches[0].score").value(0.92))
                .andExpect(jsonPath("$.matches[0].source").value("BOTH"));
    }

    @Test
    void compareCv_returnsMatchAndMapsNotFoundOrUnprocessable() throws Exception {
        CvJobMatchResponse match = new CvJobMatchResponse(
                JOB_ID, CV_ID, CANDIDATE_ID, 0.87, "gemini-embedding-001", CvMatchSource.APPLICANT);
        when(matchingUseCase.compareCv(VIEWER, JOB_ID, CV_ID))
                .thenReturn(match)
                .thenThrow(new ResourceNotFoundException("Vacancy not found"))
                .thenThrow(new BusinessRuleException("Only published jobs can be compared against CVs."));

        mvc.perform(get("/api/v1/jobs/{jobId}/cvs/{cvId}/match", JOB_ID, CV_ID)
                        .with(asMemberWith(USER_ID, TENANT_ID, Permission.APPLICATIONS_VIEW_ALL)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.score").value(0.87))
                .andExpect(jsonPath("$.source").value("APPLICANT"));

        mvc.perform(get("/api/v1/jobs/{jobId}/cvs/{cvId}/match", JOB_ID, CV_ID)
                        .with(asMemberWith(USER_ID, TENANT_ID, Permission.APPLICATIONS_VIEW_ALL)))
                .andExpect(status().isNotFound());

        mvc.perform(get("/api/v1/jobs/{jobId}/cvs/{cvId}/match", JOB_ID, CV_ID)
                        .with(asMemberWith(USER_ID, TENANT_ID, Permission.APPLICATIONS_VIEW_ALL)))
                .andExpect(status().isUnprocessableEntity());
    }

    @Test
    void endpoints_rejectUnauthenticatedAndCandidateTokens() throws Exception {
        mvc.perform(get("/api/v1/jobs/{jobId}/cv-matches", JOB_ID))
                .andExpect(status().isUnauthorized());

        mvc.perform(get("/api/v1/jobs/{jobId}/cv-matches", JOB_ID)
                        .with(asUser(CANDIDATE_ID, null, "CANDIDATE")))
                .andExpect(status().isForbidden());
    }

    @Test
    void rankCvs_jobsViewAllWithoutApplicationsViewAll_scopesViewerToAssignedVacancies() throws Exception {
        VacancyViewer scopedViewer = new VacancyViewer(TENANT_ID, USER_ID, false);
        when(matchingUseCase.rankCvs(scopedViewer, JOB_ID, 20))
                .thenReturn(new CvJobMatchListResponse(JOB_ID, List.of()));

        mvc.perform(get("/api/v1/jobs/{jobId}/cv-matches", JOB_ID)
                        .with(asMemberWith(USER_ID, TENANT_ID, Permission.JOBS_VIEW_ALL)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.matches").isEmpty());
    }
}
