package com.talentpipe.job.controller;

import static com.talentpipe.testsupport.WebMvcSecurityTestConfig.asMemberWith;
import static com.talentpipe.testsupport.WebMvcSecurityTestConfig.asUser;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.talentpipe.common.exception.BusinessRuleException;
import com.talentpipe.common.exception.ResourceNotFoundException;
import com.talentpipe.job.dto.ScorecardResponse;
import com.talentpipe.job.dto.ScorecardSummary;
import com.talentpipe.job.service.InterviewScorecardService;
import com.talentpipe.job.service.VacancyViewer;
import com.talentpipe.security.Permission;
import com.talentpipe.testsupport.WebMvcSecurityTestConfig;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * {@code @WebMvcTest} slice tests for {@link InterviewScorecardController}:
 * who may read and save scorecards, how a scorecard is validated, and how
 * each refusal is reported. The service is mocked; its own behavior is covered
 * in {@code InterviewScorecardServiceTest}.
 */
@WebMvcTest(InterviewScorecardController.class)
@Import(WebMvcSecurityTestConfig.class)
class InterviewScorecardControllerTest {

    private static final UUID TENANT = UUID.randomUUID();
    private static final UUID USER = UUID.randomUUID();
    private static final UUID JOB = UUID.randomUUID();
    private static final UUID STAGE = UUID.randomUUID();
    private static final String ONE = "/api/v1/jobs/{jobId}/stages/{stageId}/scorecard";

    private static final VacancyViewer SEES_ALL = new VacancyViewer(TENANT, USER, true);

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoBean
    private InterviewScorecardService scorecards;

    private final ScorecardResponse saved = new ScorecardResponse(STAGE, "Technical interview", 10,
            List.of(new ScorecardResponse.Criterion(UUID.randomUUID(), 0, "Problem solving", null, 10)),
            Instant.parse("2026-12-21T10:00:00Z"));

    // ------------------------------------------------------------------ reads

    @Test
    void list_namesEachInterviewRound_andWhetherItsScorecardIsDefined() throws Exception {
        when(scorecards.list(SEES_ALL, JOB)).thenReturn(List.of(
                new ScorecardSummary(STAGE, "Technical interview", 2, true, 3),
                new ScorecardSummary(UUID.randomUUID(), "Final interview", 3, false, 0)));

        mockMvc.perform(get("/api/v1/jobs/{jobId}/scorecards", JOB).with(as("HR_MANAGER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].stageId").value(STAGE.toString()))
                .andExpect(jsonPath("$[0].defined").value(true))
                .andExpect(jsonPath("$[0].criterionCount").value(3))
                .andExpect(jsonPath("$[1].defined").value(false));
    }

    @Test
    void anInterviewer_mayReadAScorecard_ofAVacancyTheyWorkOn() throws Exception {
        VacancyViewer worksOnIt = new VacancyViewer(TENANT, USER, false);
        when(scorecards.get(worksOnIt, JOB, STAGE)).thenReturn(saved);

        mockMvc.perform(get(ONE, JOB, STAGE).with(as("INTERVIEWER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.maxScore").value(10))
                .andExpect(jsonPath("$.criteria[0].name").value("Problem solving"))
                .andExpect(jsonPath("$.criteria[0].maxScore").value(10));
    }

    @Test
    void anotherCompanysVacancy_isNotFound() throws Exception {
        when(scorecards.get(SEES_ALL, JOB, STAGE)).thenThrow(new ResourceNotFoundException("Vacancy not found"));
        when(scorecards.replace(eq(SEES_ALL), eq(JOB), eq(STAGE), any()))
                .thenThrow(new ResourceNotFoundException("Vacancy not found"));

        mockMvc.perform(get(ONE, JOB, STAGE).with(as("HR_MANAGER"))).andExpect(status().isNotFound());
        mockMvc.perform(json(put(ONE, JOB, STAGE), body("Communication")).with(as("HR_MANAGER")))
                .andExpect(status().isNotFound());
    }

    @Test
    void aStageThatIsNotAnInterview_isRefused() throws Exception {
        when(scorecards.replace(eq(SEES_ALL), eq(JOB), eq(STAGE), any()))
                .thenThrow(new BusinessRuleException("Scorecards can only be added to interview stages."));

        mockMvc.perform(json(put(ONE, JOB, STAGE), body("Communication")).with(as("HR_MANAGER")))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.message").value("Scorecards can only be added to interview stages."));
    }

    // ------------------------------------------------------------ permissions

    @ParameterizedTest
    @ValueSource(strings = {"COMPANY_ADMIN", "HR_MANAGER"})
    void whoeverManagesVacancies_maySaveAScorecard(String role) throws Exception {
        when(scorecards.replace(eq(SEES_ALL), eq(JOB), eq(STAGE), any())).thenReturn(saved);

        mockMvc.perform(json(put(ONE, JOB, STAGE), body(" Problem solving ")).with(as(role)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.criteria[0].name").value("Problem solving"));

        verify(scorecards).replace(eq(SEES_ALL), eq(JOB), eq(STAGE),
                argThat(request -> request.criteria().get(0).name().equals(" Problem solving ")));
    }

    @Test
    void someoneWhoOnlySchedulesInterviews_maySaveAScorecard() throws Exception {
        VacancyViewer scheduler = new VacancyViewer(TENANT, USER, false);
        when(scorecards.replace(eq(scheduler), eq(JOB), eq(STAGE), any())).thenReturn(saved);

        mockMvc.perform(json(put(ONE, JOB, STAGE), body("Communication"))
                        .with(asMemberWith(USER, TENANT, Permission.INTERVIEWS_SCHEDULE)))
                .andExpect(status().isOk());
    }

    @Test
    void withoutPermission_savingIsForbidden() throws Exception {
        mockMvc.perform(json(put(ONE, JOB, STAGE), body("Communication")).with(as("INTERVIEWER")))
                .andExpect(status().isForbidden());
        mockMvc.perform(json(put(ONE, JOB, STAGE), body("Communication"))
                        .with(asMemberWith(USER, TENANT, Permission.APPLICATIONS_MANAGE)))
                .andExpect(status().isForbidden());

        verifyNoInteractions(scorecards);
    }

    @ParameterizedTest
    @ValueSource(strings = {"CANDIDATE", "SUPER_ADMIN"})
    void anyoneOutsideACompany_isForbidden(String role) throws Exception {
        mockMvc.perform(get("/api/v1/jobs/{jobId}/scorecards", JOB).with(as(role))).andExpect(status().isForbidden());
        mockMvc.perform(get(ONE, JOB, STAGE).with(as(role))).andExpect(status().isForbidden());
        mockMvc.perform(json(put(ONE, JOB, STAGE), body("Communication")).with(as(role)))
                .andExpect(status().isForbidden());

        verifyNoInteractions(scorecards);
    }

    @Test
    void withoutAToken_everyEndpointAnswers401() throws Exception {
        mockMvc.perform(get("/api/v1/jobs/{jobId}/scorecards", JOB)).andExpect(status().isUnauthorized());
        mockMvc.perform(json(put(ONE, JOB, STAGE), body("Communication"))).andExpect(status().isUnauthorized());

        verifyNoInteractions(scorecards);
    }

    // ------------------------------------------------------------- validation

    @Test
    void anEmptyScorecard_isRefused() throws Exception {
        mockMvc.perform(json(put(ONE, JOB, STAGE), Map.of("criteria", List.of())).with(as("HR_MANAGER")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("criteria"));
        mockMvc.perform(json(put(ONE, JOB, STAGE), Map.of()).with(as("HR_MANAGER")))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(scorecards);
    }

    @Test
    void moreThanTwentyCriteria_areRefused() throws Exception {
        List<Map<String, Object>> criteria = new ArrayList<>();
        for (int i = 1; i <= 21; i++) {
            criteria.add(Map.of("name", "Criterion " + i));
        }

        mockMvc.perform(json(put(ONE, JOB, STAGE), Map.of("criteria", criteria)).with(as("HR_MANAGER")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[0].message").value("A scorecard needs between 1 and 20 criteria."));

        verifyNoInteractions(scorecards);
    }

    @Test
    void aRepeatedName_isReportedOnTheRowThatRepeatsIt() throws Exception {
        mockMvc.perform(json(put(ONE, JOB, STAGE), body("Communication", "Teamwork", " communication "))
                        .with(as("HR_MANAGER")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[*].field", containsInAnyOrder("criteria[2].name")))
                .andExpect(jsonPath("$.fieldErrors[0].message").value("Each criterion needs a different name."));

        verifyNoInteractions(scorecards);
    }

    @Test
    void aBlankName_andAScaleOtherThanTen_areRefused() throws Exception {
        Map<String, Object> blank = new HashMap<>();
        blank.put("name", "  ");
        Map<String, Object> outOfFive = Map.of("name", "Teamwork", "maxScore", 5);

        mockMvc.perform(json(put(ONE, JOB, STAGE), Map.of("criteria", List.of(blank, outOfFive)))
                        .with(as("HR_MANAGER")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[*].field",
                        containsInAnyOrder("criteria[0].name", "criteria[1].maxScore")))
                .andExpect(jsonPath("$.fieldErrors[?(@.field == 'criteria[1].maxScore')].message")
                        .value("Each criterion is scored out of 10."));

        verifyNoInteractions(scorecards);
    }

    // ---------------------------------------------------------------- helpers

    private static RequestPostProcessor as(String role) {
        return asUser(USER, TENANT, role);
    }

    private static Map<String, Object> body(String... names) {
        return Map.of("criteria", java.util.Arrays.stream(names).map(name -> Map.of("name", name)).toList());
    }

    private MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, Object body) throws Exception {
        return request.contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(body));
    }
}
