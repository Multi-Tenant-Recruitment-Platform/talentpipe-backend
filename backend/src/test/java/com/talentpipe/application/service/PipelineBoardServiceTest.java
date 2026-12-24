package com.talentpipe.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.talentpipe.application.dto.ApplicantPage;
import com.talentpipe.application.dto.PipelineBoard;
import com.talentpipe.application.entity.ReviewStatus;
import com.talentpipe.common.exception.ResourceNotFoundException;
import com.talentpipe.job.dto.VacancyScreeningView;
import com.talentpipe.job.entity.JobStage;
import com.talentpipe.job.repository.JobStageRepository;
import com.talentpipe.job.service.JobScreeningFacade;
import com.talentpipe.job.service.VacancyViewer;
import com.talentpipe.pipeline.entity.StageType;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.invocation.InvocationOnMock;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

/** MRP-405: the board query's shape, blind labels until Onboard, counts, thresholds and scope. */
class PipelineBoardServiceTest {

    private final JobScreeningFacade facades = mock(JobScreeningFacade.class);
    private final JobStageRepository stageRepository = mock(JobStageRepository.class);
    private final StageScorecards scorecards = mock(StageScorecards.class);
    private final NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
    private final PipelineBoardService service =
            new PipelineBoardService(facades, stageRepository, scorecards, jdbc);

    private final UUID tenantId = UUID.randomUUID();
    private final UUID userId = UUID.randomUUID();
    private final UUID jobId = UUID.randomUUID();
    private final VacancyViewer viewer = new VacancyViewer(tenantId, userId, true);
    private final UUID applyId = UUID.randomUUID();
    private final UUID screeningId = UUID.randomUUID();
    private final UUID interviewId = UUID.randomUUID();
    private final UUID onboardId = UUID.randomUUID();
    private final Instant now = Instant.parse("2026-12-24T10:00:00Z");

    private JobStage apply;
    private JobStage screening;
    private JobStage interview;
    private JobStage onboard;

    @BeforeEach
    void fourStages() {
        apply = stage(applyId, "Applied", StageType.POST_APPLICATION, 0);
        screening = stage(screeningId, "Screening", StageType.SCREENING, 1);
        interview = stage(interviewId, "Interview", StageType.INTERVIEW, 2);
        onboard = stage(onboardId, "Onboard", StageType.ONBOARD, 3);
        when(stageRepository.findAllByJobIdOrderByPositionAsc(jobId)).thenReturn(List.of(apply, screening,
                interview, onboard));
        when(scorecards.definedStageIds(jobId)).thenReturn(Set.of(interviewId));
    }

    private static JobStage stage(UUID id, String name, StageType type, int position) {
        JobStage stage = mock(JobStage.class);
        when(stage.getId()).thenReturn(id);
        when(stage.getName()).thenReturn(name);
        when(stage.getStageType()).thenReturn(type);
        when(stage.getPosition()).thenReturn(position);
        return stage;
    }

    @Test
    void blindMode_masksCardsUntilOnboard_andCountsActiveCardsPerStage() throws Exception {
        when(facades.requireReadableForApplications(viewer, jobId))
                .thenReturn(new VacancyScreeningView(jobId, true, 80, 70));
        stubRows(
                cardRow(UUID.randomUUID(), 1, screeningId, "SCREENING", "Kasun Perera", 91, ReviewStatus.AUTO_ADVANCED,
                        "SHORTLISTED", null, Timestamp.from(now.minusSeconds(3600)), null),
                cardRow(UUID.randomUUID(), 2, onboardId, "ONBOARD", "Onboarded Person", 85,
                        ReviewStatus.ADVANCED_BY_RECRUITER, "SHORTLISTED", 0L,
                        Timestamp.from(now.minusSeconds(7200)), Timestamp.from(now.minusSeconds(600))),
                cardRow(UUID.randomUUID(), 3, screeningId, "SCREENING", "Rejected Person", 20,
                        ReviewStatus.REJECTED, "REJECTED", null, Timestamp.from(now.minusSeconds(100)), null));

        PipelineBoard board = service.board(viewer, jobId, true);

        assertThat(board.blind()).isTrue();
        assertThat(board.thresholds()).isEqualTo(new ApplicantPage.Thresholds(80, 70, true));
        assertThat(board.inactiveCount()).isEqualTo(1);
        assertThat(board.lastChangedAt()).isEqualTo(now);
        assertThat(board.cards()).hasSize(3);
        assertThat(board.cards().get(0).candidateName()).isEqualTo("Applicant #1");
        assertThat(board.cards().get(0).score()).isEqualTo(91);
        assertThat(board.cards().get(0).scoreStatus()).isEqualTo("SCORED");
        assertThat(board.cards().get(0).stageEnteredAt()).isEqualTo(now.minusSeconds(3600));
        // Onboard reveals the real name even in blind mode.
        assertThat(board.cards().get(1).candidateName()).isEqualTo("Onboarded Person");
        assertThat(board.cards().get(1).stageEnteredAt()).isEqualTo(now.minusSeconds(600));
        assertThat(board.cards().get(2).stageEnteredAt()).isEqualTo(now.minusSeconds(100));

        PipelineBoard.Column screeningColumn = board.stages().get(1);
        assertThat(screeningColumn.count()).isEqualTo(1); // rejected card does not count as active
        assertThat(screeningColumn.scorecardDefined()).isNull();
        PipelineBoard.Column interviewColumn = board.stages().get(2);
        assertThat(interviewColumn.scorecardDefined()).isTrue();
        assertThat(board.stages().get(0).count()).isZero();
        assertThat(board.stages().get(3).count()).isEqualTo(1);
    }

    @Test
    void withoutBlindMode_namesShow_andMissingThresholdsUseTheDefaults() throws Exception {
        when(facades.requireReadableForApplications(viewer, jobId))
                .thenReturn(new VacancyScreeningView(jobId, false, null, null));
        stubRows(cardRow(UUID.randomUUID(), 1, screeningId, "SCREENING", "Kasun Perera", null,
                ReviewStatus.MANUAL_REVIEW, "IN_REVIEW", null, Timestamp.from(now), null));

        PipelineBoard board = service.board(viewer, jobId, false);

        assertThat(board.blind()).isFalse();
        assertThat(board.thresholds()).isEqualTo(new ApplicantPage.Thresholds(80, 70, false));
        assertThat(board.cards()).singleElement().satisfies(card -> {
            assertThat(card.candidateName()).isEqualTo("Kasun Perera");
            assertThat(card.score()).isNull();
            assertThat(card.scoreStatus()).isEqualTo("PENDING");
            assertThat(card.reviewStatus()).isEqualTo(ReviewStatus.MANUAL_REVIEW);
            assertThat(card.stageEnteredAt()).isEqualTo(now);
        });
    }

    @Test
    void aVacancyOutsideTheViewersScope_isNotFound() {
        when(facades.requireReadableForApplications(viewer, jobId))
                .thenThrow(new ResourceNotFoundException("Vacancy not found"));

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.board(viewer, jobId, false))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    // ---------------------------------------------------------------- helpers

    private ResultSet cardRow(UUID id, long seq, UUID stageId, String stageType, String fullName,
                              Integer score, ReviewStatus review, String status, Long version,
                              Timestamp enteredAt, Timestamp eventEnteredAt) throws Exception {
        ResultSet rs = mock(ResultSet.class);
        String scoreStatus = score == null ? null : "SCORED";
        when(rs.getObject("id", UUID.class)).thenReturn(id);
        when(rs.getLong("seq")).thenReturn(seq);
        when(rs.getTimestamp("created_at")).thenReturn(enteredAt);
        when(rs.getString("review_status")).thenReturn(review.name());
        when(rs.getString("status")).thenReturn(status);
        when(rs.getObject("current_stage_id", UUID.class)).thenReturn(stageId);
        when(rs.getLong("version")).thenReturn(version == null ? 0L : version);
        when(rs.getString("full_name")).thenReturn(fullName);
        when(rs.getObject("overall_score")).thenReturn(score);
        when(rs.getString("score_status")).thenReturn(scoreStatus);
        when(rs.getString("stage_type")).thenReturn(stageType);
        when(rs.getTimestamp("stage_entered_at")).thenReturn(eventEnteredAt);
        return rs;
    }

    @SuppressWarnings("unchecked")
    private void stubRows(ResultSet... rows) {
        when(jdbc.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer((InvocationOnMock invocation) -> {
                    RowMapper<PipelineBoard.Card> mapper = invocation.getArgument(2);
                    return java.util.Arrays.stream(rows).map(rs -> {
                        try {
                            return mapper.mapRow(rs, 0);
                        } catch (java.sql.SQLException ex) {
                            throw new RuntimeException(ex);
                        }
                    }).toList();
                });
        when(jdbc.queryForObject(argThat((String sql) -> sql != null && sql.contains("count(*)")),
                any(MapSqlParameterSource.class), eq(Long.class))).thenReturn(1L);
        when(jdbc.queryForObject(argThat((String sql) -> sql != null && sql.contains("greatest")),
                any(MapSqlParameterSource.class), eq(Timestamp.class))).thenReturn(Timestamp.from(now));
    }
}
