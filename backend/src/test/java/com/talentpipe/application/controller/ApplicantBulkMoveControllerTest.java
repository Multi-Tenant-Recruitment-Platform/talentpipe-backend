package com.talentpipe.application.controller;

import static com.talentpipe.testsupport.WebMvcSecurityTestConfig.asMemberWith;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.talentpipe.application.dto.BulkMoveRequest;
import com.talentpipe.application.dto.BulkMoveResponse;
import com.talentpipe.application.service.ApplicantBulkMoveService;
import com.talentpipe.common.exception.ScorecardRequiredException;
import com.talentpipe.job.service.VacancyViewer;
import com.talentpipe.security.Permission;
import com.talentpipe.testsupport.WebMvcSecurityTestConfig;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** The bulk move endpoint: who may call it, what it accepts, and how a missing scorecard is answered. */
@WebMvcTest(ApplicantBulkMoveController.class)
@Import(WebMvcSecurityTestConfig.class)
class ApplicantBulkMoveControllerTest {

    private static final UUID TENANT_ID = UUID.randomUUID();
    private static final UUID USER_ID = UUID.randomUUID();
    private static final UUID JOB_ID = UUID.randomUUID();
    private static final UUID STAGE_ID = UUID.randomUUID();

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private ApplicantBulkMoveService bulkMoves;

    @Test
    void fiftyApplicants_areAccepted_andTheActorIsPassedOn() throws Exception {
        when(bulkMoves.move(any(), any(), any(), any()))
                .thenReturn(new BulkMoveResponse(STAGE_ID, List.of(), List.of()));

        send(Permission.APPLICATIONS_MANAGE, 50).andExpect(status().isOk())
                .andExpect(jsonPath("$.stageId").value(STAGE_ID.toString()));

        verify(bulkMoves).move(eq(new VacancyViewer(TENANT_ID, USER_ID, false)), eq(USER_ID), eq(JOB_ID),
                any(BulkMoveRequest.class));
    }

    @Test
    void noneOrMoreThanFifty_isABadRequest() throws Exception {
        send(Permission.APPLICATIONS_MANAGE, 0).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        send(Permission.APPLICATIONS_MANAGE, 51).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[0].message").value("You can move up to 50 candidates at a time."));
        verifyNoInteractions(bulkMoves);
    }

    @Test
    void withoutApplicationsManage_isForbidden() throws Exception {
        send(Permission.APPLICATIONS_VIEW_ALL, 1).andExpect(status().isForbidden());
        verifyNoInteractions(bulkMoves);
    }

    @Test
    void aMissingScorecard_isAnsweredWithItsOwnCodeAndTheStage() throws Exception {
        when(bulkMoves.move(any(), any(), any(), any())).thenThrow(new ScorecardRequiredException(STAGE_ID));

        send(Permission.APPLICATIONS_MANAGE, 1).andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("SCORECARD_REQUIRED"))
                .andExpect(jsonPath("$.details.stageId").value(STAGE_ID.toString()))
                .andExpect(jsonPath("$.message").value("The scorecard for this interview has not been defined yet; "
                        + "please define it before advancing candidates to the interview stage."));
    }

    private ResultActions send(Permission permission, int applicants) throws Exception {
        String ids = Stream.generate(() -> "\"" + UUID.randomUUID() + "\"").limit(applicants)
                .collect(Collectors.joining(","));
        return mockMvc.perform(post("/api/v1/jobs/{id}/applicants/bulk-move", JOB_ID)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"stageId\":\"" + STAGE_ID + "\",\"applicationIds\":[" + ids + "]}")
                .with(asMemberWith(USER_ID, TENANT_ID, permission)));
    }
}
