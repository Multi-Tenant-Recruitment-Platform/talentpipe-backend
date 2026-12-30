package com.talentpipe.application.controller;

import static com.talentpipe.testsupport.WebMvcSecurityTestConfig.asMemberWith;
import static com.talentpipe.testsupport.WebMvcSecurityTestConfig.asUser;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.talentpipe.application.dto.OverrideDecisionRequest;
import com.talentpipe.application.entity.ReviewStatus;
import com.talentpipe.application.service.ApplicantQueryService;
import com.talentpipe.application.service.ApplicantReviewService;
import com.talentpipe.application.service.ApplicantVacancyService;
import com.talentpipe.candidate.service.CandidateCvService;
import com.talentpipe.job.service.VacancyViewer;
import com.talentpipe.security.Permission;
import com.talentpipe.testsupport.WebMvcSecurityTestConfig;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * The applicants area's endpoints: who may call them, what reaches the
 * services, and how the CV is served.
 */
@WebMvcTest({ApplicantReviewController.class, ApplicantController.class})
@Import(WebMvcSecurityTestConfig.class)
class ApplicantReviewControllerTest {

    private static final UUID TENANT_ID = UUID.randomUUID();
    private static final UUID USER_ID = UUID.randomUUID();
    private static final UUID APPLICATION_ID = UUID.randomUUID();
    private static final UUID JOB_ID = UUID.randomUUID();

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private ApplicantVacancyService vacancies;

    @MockitoBean
    private ApplicantReviewService reviews;

    @MockitoBean
    private ApplicantQueryService applicants;

    @Test
    void theVacancyList_isScopedToWhatTheCallerWorksOn_withoutViewAll() throws Exception {
        when(vacancies.list(any(), any())).thenReturn(List.of());

        mockMvc.perform(get("/api/v1/applicants/vacancies").param("status", "closed")
                        .with(asUser(USER_ID, TENANT_ID, "INTERVIEWER")))
                .andExpect(status().isOk());

        verify(vacancies).list(new VacancyViewer(TENANT_ID, USER_ID, false), "closed");
    }

    @Test
    void theReview_seesEveryVacancy_withViewAll() throws Exception {
        mockMvc.perform(get("/api/v1/applications/{id}/review", APPLICATION_ID)
                        .with(asMemberWith(USER_ID, TENANT_ID, Permission.APPLICATIONS_VIEW_ALL)))
                .andExpect(status().isOk());

        verify(reviews).review(new VacancyViewer(TENANT_ID, USER_ID, true), APPLICATION_ID);
    }

    @Test
    void sendingToInterview_passesTheActorAndTheVersionSeen() throws Exception {
        mockMvc.perform(post("/api/v1/applications/{id}/advance-to-interview", APPLICATION_ID)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"version\":3}")
                        .with(asMemberWith(USER_ID, TENANT_ID, Permission.APPLICATIONS_MANAGE)))
                .andExpect(status().isOk());

        verify(reviews).advanceToInterview(new VacancyViewer(TENANT_ID, USER_ID, false), USER_ID,
                APPLICATION_ID, 3L);
    }

    @Test
    void sendingToInterview_needsApplicationsManage() throws Exception {
        mockMvc.perform(post("/api/v1/applications/{id}/advance-to-interview", APPLICATION_ID)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"version\":3}")
                        .with(asMemberWith(USER_ID, TENANT_ID, Permission.APPLICATIONS_VIEW_ALL)))
                .andExpect(status().isForbidden());

        verify(reviews, never()).advanceToInterview(any(), any(), any(), anyLong());
    }

    @Test
    void sendingToInterview_withoutAVersion_isABadRequest() throws Exception {
        mockMvc.perform(post("/api/v1/applications/{id}/advance-to-interview", APPLICATION_ID)
                        .contentType(MediaType.APPLICATION_JSON).content("{}")
                        .with(asMemberWith(USER_ID, TENANT_ID, Permission.APPLICATIONS_MANAGE)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void aPdfCv_canBeShownInline_andIsNeverCachedOrSniffed() throws Exception {
        when(reviews.cv(any(), eq(APPLICATION_ID))).thenReturn(
                new CandidateCvService.CvDownloadPayload("ann.pdf", "application/pdf", new byte[] {1, 2, 3}));

        mockMvc.perform(get("/api/v1/applications/{id}/cv", APPLICATION_ID).param("disposition", "inline")
                        .with(asUser(USER_ID, TENANT_ID, "HR_MANAGER")))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.startsWith("inline")))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
                .andExpect(content().contentType("application/pdf"))
                .andExpect(content().bytes(new byte[] {1, 2, 3}));
    }

    @Test
    void aWordCv_isAlwaysDownloaded_evenWhenAskedInline() throws Exception {
        when(reviews.cv(any(), eq(APPLICATION_ID))).thenReturn(new CandidateCvService.CvDownloadPayload("ann.docx",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document", new byte[] {1}));

        mockMvc.perform(get("/api/v1/applications/{id}/cv", APPLICATION_ID).param("disposition", "inline")
                        .with(asUser(USER_ID, TENANT_ID, "HR_MANAGER")))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.startsWith("attachment")));
    }

    @Test
    void theApplicantList_passesEveryOptionThrough() throws Exception {
        mockMvc.perform(get("/api/v1/jobs/{jobId}/applicants", JOB_ID)
                        .param("band", "manual").param("q", "ann").param("sort", "score")
                        .param("direction", "asc").param("page", "2").param("size", "10")
                        .with(asUser(USER_ID, TENANT_ID, "HR_MANAGER")))
                .andExpect(status().isOk());

        verify(applicants).list(new VacancyViewer(TENANT_ID, USER_ID, true), JOB_ID, "manual", "ann", "score",
                "asc", 2, 10);
    }

    @Test
    void theApplicantSummary_isOpenToAnyMember() throws Exception {
        mockMvc.perform(get("/api/v1/jobs/{jobId}/applicants/summary", JOB_ID)
                        .with(asUser(USER_ID, TENANT_ID, "INTERVIEWER")))
                .andExpect(status().isOk());

        verify(applicants).summary(new VacancyViewer(TENANT_ID, USER_ID, false), JOB_ID);
    }

    @Test
    void anAnonymousCaller_isTurnedAway() throws Exception {
        mockMvc.perform(get("/api/v1/applicants/vacancies"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void overrideDecision_enforcesPermissionValidationAndCallsService() throws Exception {
        String body = """
                {"targetStatus":"ADVANCED_BY_RECRUITER","version":2,"reason":"Strong referral"}
                """;
        mockMvc.perform(post("/api/v1/applications/{id}/override-decision", APPLICATION_ID)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(post("/api/v1/applications/{id}/override-decision", APPLICATION_ID)
                        .contentType(MediaType.APPLICATION_JSON).content(body)
                        .with(asMemberWith(USER_ID, TENANT_ID, Permission.APPLICATIONS_MANAGE)))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/v1/applications/{id}/override-decision", APPLICATION_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetStatus\":\"ADVANCED_BY_RECRUITER\",\"version\":2,\"reason\":\"  \"}")
                        .with(asMemberWith(USER_ID, TENANT_ID, Permission.APPLICATIONS_OVERRIDE)))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/v1/applications/{id}/override-decision", APPLICATION_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetStatus\":\"ADVANCED_BY_RECRUITER\",\"version\":2,\"reason\":\""
                                + "x".repeat(501) + "\"}")
                        .with(asMemberWith(USER_ID, TENANT_ID, Permission.APPLICATIONS_OVERRIDE)))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/v1/applications/{id}/override-decision", APPLICATION_ID)
                        .contentType(MediaType.APPLICATION_JSON).content(body)
                        .with(asMemberWith(USER_ID, TENANT_ID, Permission.APPLICATIONS_OVERRIDE)))
                .andExpect(status().isOk());

        verify(reviews).overrideDecision(
                new VacancyViewer(TENANT_ID, USER_ID, false),
                USER_ID,
                APPLICATION_ID,
                new OverrideDecisionRequest(ReviewStatus.ADVANCED_BY_RECRUITER, 2L, "Strong referral"));
    }
}
