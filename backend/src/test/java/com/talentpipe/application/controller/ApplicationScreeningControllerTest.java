package com.talentpipe.application.controller;

import static com.talentpipe.testsupport.WebMvcSecurityTestConfig.asUser;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.talentpipe.application.dto.ApplicationListQuery;
import com.talentpipe.application.dto.RecommendationBand;
import com.talentpipe.application.dto.RescoreAcceptedResponse;
import com.talentpipe.application.dto.ScoredApplicationResponse;
import com.talentpipe.application.dto.ScoredApplicationResponse.ApplicantView;
import com.talentpipe.application.dto.ScoredApplicationResponse.ScreeningDetail;
import com.talentpipe.application.entity.ApplicationStatus;
import com.talentpipe.application.entity.ScreeningStatus;
import com.talentpipe.application.service.RecruiterScreeningService;
import com.talentpipe.common.dto.PageResponse;
import com.talentpipe.common.exception.BusinessRuleException;
import com.talentpipe.common.exception.InvalidRequestException;
import com.talentpipe.common.exception.ResourceNotFoundException;
import com.talentpipe.job.service.VacancyViewer;
import com.talentpipe.testsupport.WebMvcSecurityTestConfig;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(ApplicationScreeningController.class)
@Import(WebMvcSecurityTestConfig.class)
class ApplicationScreeningControllerTest {

    private static final UUID TENANT = UUID.randomUUID();
    private static final UUID USER = UUID.randomUUID();
    private static final UUID JOB_ID = UUID.randomUUID();
    private static final UUID APP_ID = UUID.randomUUID();

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private RecruiterScreeningService service;

    @Test
    void listApplications_enforcesAuthenticationAndMemberRole() throws Exception {
        mockMvc.perform(get("/api/v1/jobs/{jobId}/applications", JOB_ID))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/v1/jobs/{jobId}/applications", JOB_ID)
                        .with(asUser(USER, null, "CANDIDATE")))
                .andExpect(status().isForbidden());

        verifyNoInteractions(service);
    }

    @Test
    void listApplications_passesApplicationsViewAllFlagAndReturnsCamelCasePage() throws Exception {
        ScoredApplicationResponse item = new ScoredApplicationResponse(
                APP_ID, JOB_ID, ApplicationStatus.APPLIED, Instant.parse("2026-11-27T08:00:00Z"),
                new ApplicantView(UUID.randomUUID(), "Kasun Perera", "kasun@mail.test"),
                new ScreeningDetail(
                        ScreeningStatus.SCORED, 91, RecommendationBand.AUTO_SHORTLIST,
                        "Strong match.", List.of("Java"), List.of(), List.of(),
                        "gemini-2.5-flash", "v1", false, null, Instant.parse("2026-11-27T08:01:00Z")));

        when(service.listForVacancy(eq(new VacancyViewer(TENANT, USER, true)), eq(JOB_ID), any()))
                .thenReturn(new PageResponse<>(List.of(item), 0, 20, 1, 1));

        mockMvc.perform(get("/api/v1/jobs/{jobId}/applications", JOB_ID)
                        .queryParam("sort", "score")
                        .with(asUser(USER, TENANT, "HR_MANAGER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].id").value(APP_ID.toString()))
                .andExpect(jsonPath("$.content[0].applicant.name").value("Kasun Perera"))
                .andExpect(jsonPath("$.content[0].screening.overallScore").value(91))
                .andExpect(jsonPath("$.content[0].screening.recommendationBand").value("AUTO_SHORTLIST"));

        verify(service).listForVacancy(
                new VacancyViewer(TENANT, USER, true),
                JOB_ID,
                new ApplicationListQuery("score", null, null, null));
    }

    @Test
    void listApplications_scopesInterviewerWithoutViewAll_andTranslatesErrors() throws Exception {
        when(service.listForVacancy(eq(new VacancyViewer(TENANT, USER, false)), eq(JOB_ID), any()))
                .thenThrow(new InvalidRequestException("Invalid sort parameter"));

        mockMvc.perform(get("/api/v1/jobs/{jobId}/applications", JOB_ID)
                        .queryParam("sort", "bad")
                        .with(asUser(USER, TENANT, "INTERVIEWER")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));

        mockMvc.perform(get("/api/v1/jobs/not-a-uuid/applications")
                        .with(asUser(USER, TENANT, "COMPANY_ADMIN")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_PARAMETER"));
    }

    @Test
    void rescore_requiresApplicationsManagePermission_andMaps202AndErrors() throws Exception {
        mockMvc.perform(post("/api/v1/applications/{applicationId}/rescore", APP_ID)
                        .with(asUser(USER, TENANT, "INTERVIEWER")))
                .andExpect(status().isForbidden());

        when(service.requestRescore(new VacancyViewer(TENANT, USER, true), APP_ID))
                .thenReturn(new RescoreAcceptedResponse(APP_ID, ScreeningStatus.PENDING));

        mockMvc.perform(post("/api/v1/applications/{applicationId}/rescore", APP_ID)
                        .with(asUser(USER, TENANT, "HR_MANAGER")))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.applicationId").value(APP_ID.toString()))
                .andExpect(jsonPath("$.screeningStatus").value("PENDING"));

        UUID missingId = UUID.randomUUID();
        when(service.requestRescore(any(), eq(missingId)))
                .thenThrow(new ResourceNotFoundException("Application not found"));
        mockMvc.perform(post("/api/v1/applications/{applicationId}/rescore", missingId)
                        .with(asUser(USER, TENANT, "HR_MANAGER")))
                .andExpect(status().isNotFound());

        UUID withdrawnId = UUID.randomUUID();
        when(service.requestRescore(any(), eq(withdrawnId)))
                .thenThrow(new BusinessRuleException("Withdrawn applications cannot be re-screened."));
        mockMvc.perform(post("/api/v1/applications/{applicationId}/rescore", withdrawnId)
                        .with(asUser(USER, TENANT, "HR_MANAGER")))
                .andExpect(status().isUnprocessableEntity());
    }
}
