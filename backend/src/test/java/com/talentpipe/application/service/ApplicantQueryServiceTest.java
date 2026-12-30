package com.talentpipe.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.talentpipe.application.dto.ApplicantPage;
import com.talentpipe.application.dto.ApplicantRow;
import com.talentpipe.application.dto.ApplicantSummary;
import com.talentpipe.application.entity.ReviewStatus;
import com.talentpipe.common.exception.InvalidRequestException;
import com.talentpipe.job.dto.VacancyScreeningView;
import com.talentpipe.job.service.JobScreeningFacade;
import com.talentpipe.job.service.VacancyViewer;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

/** The applicant list: its query-string parsing, its bind parameters, and how a row is shown. */
class ApplicantQueryServiceTest {

    private final JobScreeningFacade screeningFacade = mock(JobScreeningFacade.class);
    private final NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
    private final ApplicantQueryService service = new ApplicantQueryService(screeningFacade, jdbc);

    private final UUID jobId = UUID.randomUUID();
    private final VacancyViewer viewer = new VacancyViewer(UUID.randomUUID(), UUID.randomUUID(), true);
    private final Instant changed = Instant.parse("2026-12-01T09:00:00Z");
    private ResultSet rs;

    @BeforeEach
    void aVacancyTheViewerMaySee() throws SQLException {
        when(screeningFacade.requireReadableForApplications(viewer, jobId))
                .thenReturn(new VacancyScreeningView(jobId, false, null, null));

        Map<String, Object> counts = new HashMap<>();
        counts.put("all_count", 5L);
        counts.put("advanced", 2L);
        counts.put("by_recruiter", 1L);
        counts.put("manual", 1);
        counts.put("pending", null);
        counts.put("rejected", 1L);
        counts.put("withdrawn", 1L);
        when(jdbc.queryForMap(anyString(), any(MapSqlParameterSource.class))).thenReturn(counts);
        when(jdbc.queryForObject(anyString(), any(MapSqlParameterSource.class), eq(Timestamp.class)))
                .thenReturn(Timestamp.from(changed));
        when(jdbc.queryForObject(anyString(), any(MapSqlParameterSource.class), eq(Long.class))).thenReturn(45L);

        rs = mock(ResultSet.class);
        when(rs.getObject("id", UUID.class)).thenReturn(UUID.randomUUID());
        when(rs.getLong("seq")).thenReturn(4L);
        when(rs.getString("full_name")).thenReturn("Ann Perera");
        when(rs.getString("email")).thenReturn("ann@example.com");
        when(rs.getTimestamp("created_at")).thenReturn(Timestamp.from(changed));
        when(rs.getObject("final_score")).thenReturn(81);
        when(rs.getObject("semantic_match")).thenReturn(75);
        when(rs.getString("score_status")).thenReturn("SCORED");
        when(rs.getString("review_status")).thenReturn("AUTO_ADVANCED");
        when(jdbc.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(call -> List.of(call.<RowMapper<ApplicantRow>>getArgument(2).mapRow(rs, 0)));
    }

    // ------------------------------------------------------------- the page

    @Test
    void aPage_carriesItsRows_itsCounts_theThresholds_andWhenItLastChanged() {
        ApplicantPage page = service.list(viewer, jobId, null, null, null, null, 2, 20);

        assertThat(page.content()).singleElement().satisfies(row -> {
            assertThat(row.candidateName()).isEqualTo("Ann Perera");
            assertThat(row.email()).isEqualTo("ann@example.com");
            assertThat(row.score()).isEqualTo(81);
            assertThat(row.semanticMatch()).isEqualTo(75);
            assertThat(row.reviewStatus()).isEqualTo(ReviewStatus.AUTO_ADVANCED);
            assertThat(row.currentStage()).isNull();
        });
        assertThat(page.page()).isEqualTo(2);
        assertThat(page.totalElements()).isEqualTo(45);
        assertThat(page.totalPages()).isEqualTo(3);
        assertThat(page.counts().all()).isEqualTo(5);
        assertThat(page.counts().manualReview()).isEqualTo(1);
        assertThat(page.counts().pending()).isZero();
        assertThat(page.thresholds()).isEqualTo(new ApplicantPage.Thresholds(80, 70, false));
        assertThat(page.lastChangedAt()).isEqualTo(changed);
    }

    @Test
    void theOptions_areBindParameters_andTheDefaultsApply() {
        service.list(viewer, jobId, null, "  Ann ", null, null, -1, 500);

        MapSqlParameterSource params = pageParams();
        assertThat(params.getValue("allBands")).isEqualTo(true);
        assertThat(params.getValue("q")).isEqualTo("%ann%");
        assertThat(params.getValue("sort")).isEqualTo("DEFAULT");
        assertThat(params.getValue("ascending")).isEqualTo(true);
        assertThat(params.getValue("blind")).isEqualTo(false);
        assertThat(params.getValue("limit")).isEqualTo(ApplicantQueryService.MAX_PAGE_SIZE);
        assertThat(params.getValue("offset")).isEqualTo(0L);
    }

    @Test
    void aBand_narrowsTheStatuses_andAScoreSortRunsHighestFirst() {
        service.list(viewer, jobId, "auto", null, "score", null, 1, 10);

        MapSqlParameterSource params = pageParams();
        assertThat(params.getValue("allBands")).isEqualTo(false);
        assertThat(params.getValue("statuses")).isEqualTo(List.of("AUTO_ADVANCED", "ADVANCED_BY_RECRUITER"));
        assertThat(params.getValue("sort")).isEqualTo("SCORE");
        assertThat(params.getValue("ascending")).isEqualTo(false);
        assertThat(params.getValue("limit")).isEqualTo(10);
        assertThat(params.getValue("offset")).isEqualTo(10L);
    }

    @Test
    void semanticMatchSort_usesSqlPaginationHighestFirstByDefault() {
        service.list(viewer, jobId, null, null, "semanticMatch", null, 2, 15);

        MapSqlParameterSource params = pageParams();
        assertThat(params.getValue("sort")).isEqualTo("SEMANTIC_MATCH");
        assertThat(params.getValue("ascending")).isEqualTo(false);
        assertThat(params.getValue("limit")).isEqualTo(15);
        assertThat(params.getValue("offset")).isEqualTo(30L);
    }

    @Test
    void anExplicitDirection_isHonoured() {
        service.list(viewer, jobId, "withdrawn", null, "name", "desc", 0, 10);

        assertThat(pageParams().getValue("ascending")).isEqualTo(false);
    }

    @Test
    void thresholds_comeFromTheVacancyWhenItHasThem() {
        when(screeningFacade.requireReadableForApplications(viewer, jobId))
                .thenReturn(new VacancyScreeningView(jobId, false, 85, 65));

        ApplicantPage page = service.list(viewer, jobId, null, null, null, null, 0, 20);

        assertThat(page.thresholds()).isEqualTo(new ApplicantPage.Thresholds(85, 65, true));
    }

    @Test
    void inBlindMode_theSearchIsIgnored_andRowsShowOnlyTheArrivalNumber() throws SQLException {
        when(screeningFacade.requireReadableForApplications(viewer, jobId))
                .thenReturn(new VacancyScreeningView(jobId, true, null, null));
        UUID stageId = UUID.randomUUID();
        when(rs.getObject("stage_id", UUID.class)).thenReturn(stageId);
        when(rs.getString("stage_name")).thenReturn("Interview");
        when(rs.getString("stage_type")).thenReturn("INTERVIEW");
        when(rs.getObject("final_score")).thenReturn(null);
        when(rs.getObject("semantic_match")).thenReturn(null);
        when(rs.getString("score_status")).thenReturn(null);

        ApplicantPage page = service.list(viewer, jobId, null, "ann", null, null, 0, 20);

        assertThat(pageParams().getValue("q")).isNull();
        assertThat(pageParams().getValue("blind")).isEqualTo(true);
        ApplicantRow row = page.content().get(0);
        assertThat(row.candidateName()).isEqualTo("Applicant #4");
        assertThat(row.email()).isNull();
        assertThat(row.scoreStatus()).isEqualTo("PENDING");
        assertThat(row.currentStage()).isEqualTo(new ApplicantRow.StageRef(stageId, "Interview", "INTERVIEW"));
        assertThat(page.blindMode()).isTrue();
    }

    @Test
    void inBlindMode_anOnboardApplicantRevealsTheirIdentity() throws SQLException {
        when(screeningFacade.requireReadableForApplications(viewer, jobId))
                .thenReturn(new VacancyScreeningView(jobId, true, null, null));
        UUID stageId = UUID.randomUUID();
        when(rs.getObject("stage_id", UUID.class)).thenReturn(stageId);
        when(rs.getString("stage_name")).thenReturn("Onboard");
        when(rs.getString("stage_type")).thenReturn("ONBOARD");

        ApplicantRow row = service.list(viewer, jobId, null, null, null, null, 0, 20).content().get(0);

        assertThat(row.candidateName()).isEqualTo("Ann Perera");
        assertThat(row.email()).isEqualTo("ann@example.com");
        assertThat(row.currentStage()).isEqualTo(new ApplicantRow.StageRef(stageId, "Onboard", "ONBOARD"));
    }

    @Test
    void unsupportedCv_forcesNullScore_unsupportedStatus_andWarning() throws SQLException {
        when(rs.getString("cv_extraction_status")).thenReturn("EMPTY_OR_SCANNED");
        when(rs.getObject("final_score")).thenReturn(0);
        when(rs.getObject("semantic_match")).thenReturn(0);
        when(rs.getString("score_status")).thenReturn("SCORED");

        ApplicantRow row = service.list(viewer, jobId, null, null, null, null, 0, 20).content().get(0);

        assertThat(row.score()).isNull();
        assertThat(row.semanticMatch()).isNull();
        assertThat(row.scoreStatus()).isEqualTo("UNSUPPORTED_CV");
        assertThat(row.matchedSkills()).isEmpty();
        assertThat(row.missingSkills()).isEmpty();
        assertThat(row.warning()).isNotNull();
        assertThat(row.warning().label()).isEqualTo("Unsupported CV");
    }

    @Test
    void withNoCountBack_thePageIsEmpty() {
        when(jdbc.queryForObject(anyString(), any(MapSqlParameterSource.class), eq(Long.class))).thenReturn(null);

        assertThat(service.list(viewer, jobId, null, null, null, null, 0, 20).totalElements()).isZero();
    }

    @Test
    void theSummary_isTheCountsAndWhenTheyLastChanged() {
        when(jdbc.queryForObject(anyString(), any(MapSqlParameterSource.class), eq(Timestamp.class)))
                .thenReturn(null);

        ApplicantSummary summary = service.summary(viewer, jobId);

        verify(screeningFacade).requireReadableForApplications(viewer, jobId);
        assertThat(summary.counts().all()).isEqualTo(5);
        assertThat(summary.lastChangedAt()).isNull();
    }

    private MapSqlParameterSource pageParams() {
        ArgumentCaptor<MapSqlParameterSource> params = ArgumentCaptor.forClass(MapSqlParameterSource.class);
        verify(jdbc).query(anyString(), params.capture(), any(RowMapper.class));
        return params.getValue();
    }

    // ------------------------------------------------------------- parsing

    @Test
    void search_escapesLikeWildcards_soTheyMatchThemselves() {
        assertThat(ApplicantQueryService.likePattern("  Ann_%\\ ")).isEqualTo("%ann\\_\\%\\\\%");
    }

    @Test
    void aBlankSearch_searchesForNothing() {
        assertThat(ApplicantQueryService.likePattern(null)).isNull();
        assertThat(ApplicantQueryService.likePattern("   ")).isNull();
    }

    @Test
    void anOverlongSearch_isRefused() {
        String overlong = "x".repeat(101);
        assertThatThrownBy(() -> ApplicantQueryService.likePattern(overlong))
                .isInstanceOf(InvalidRequestException.class);
    }

    @Test
    void bands_acceptTheShortNamesThePillsUse() {
        assertThat(ApplicantQueryService.Band.parse(null)).isEqualTo(ApplicantQueryService.Band.ALL);
        assertThat(ApplicantQueryService.Band.parse("all")).isEqualTo(ApplicantQueryService.Band.ALL);
        assertThat(ApplicantQueryService.Band.parse("auto")).isEqualTo(ApplicantQueryService.Band.AUTO_ADVANCED);
        assertThat(ApplicantQueryService.Band.parse("MANUAL")).isEqualTo(ApplicantQueryService.Band.MANUAL_REVIEW);
        assertThat(ApplicantQueryService.Band.parse("pending")).isEqualTo(ApplicantQueryService.Band.PENDING);
        assertThat(ApplicantQueryService.Band.parse("rejected")).isEqualTo(ApplicantQueryService.Band.REJECTED);
        assertThatThrownBy(() -> ApplicantQueryService.Band.parse("shortlisted"))
                .isInstanceOf(InvalidRequestException.class);
    }

    @Test
    void everyBand_listsAtLeastOneStatus_andAllListsThemAll() {
        for (ApplicantQueryService.Band band : ApplicantQueryService.Band.values()) {
            assertThat(band.statuses()).isNotEmpty();
        }
        assertThat(ApplicantQueryService.Band.ALL.statuses()).hasSize(ReviewStatus.values().length);
        assertThat(ApplicantQueryService.Band.REJECTED.statuses())
                .containsExactly("AUTO_REJECTED", "REJECTED");
    }

    @Test
    void sorts_acceptTheirNames_andAnUnknownOneIsRefused() {
        assertThat(ApplicantQueryService.SortBy.parse(" ")).isEqualTo(ApplicantQueryService.SortBy.DEFAULT);
        assertThat(ApplicantQueryService.SortBy.parse("default")).isEqualTo(ApplicantQueryService.SortBy.DEFAULT);
        assertThat(ApplicantQueryService.SortBy.parse("semanticMatch"))
                .isEqualTo(ApplicantQueryService.SortBy.SEMANTIC_MATCH);
        assertThat(ApplicantQueryService.SortBy.parse("semantic_match"))
                .isEqualTo(ApplicantQueryService.SortBy.SEMANTIC_MATCH);
        assertThat(ApplicantQueryService.SortBy.parse("appliedAt")).isEqualTo(ApplicantQueryService.SortBy.APPLIED_AT);
        assertThatThrownBy(() -> ApplicantQueryService.SortBy.parse("salary"))
                .isInstanceOf(InvalidRequestException.class);
    }

    @Test
    void anUnknownDirection_isRefused() {
        assertThatThrownBy(() -> service.list(viewer, jobId, null, null, "name", "sideways", 0, 20))
                .isInstanceOf(InvalidRequestException.class);
    }
}
