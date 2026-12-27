package com.talentpipe.application.service;

import com.talentpipe.application.dto.ApplicantPage;
import com.talentpipe.application.dto.PipelineBoard;
import com.talentpipe.application.entity.ReviewStatus;
import com.talentpipe.application.entity.ScreeningBands;
import com.talentpipe.application.screening.BlindMode;
import com.talentpipe.job.dto.VacancyScreeningView;
import com.talentpipe.job.entity.JobStage;
import com.talentpipe.job.repository.JobStageRepository;
import com.talentpipe.job.service.JobScreeningFacade;
import com.talentpipe.job.service.VacancyViewer;
import com.talentpipe.pipeline.entity.StageType;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The live pipeline board for one vacancy (MRP-405).
 *
 * <p>Read in three small aggregate queries: the stages (with whether each
 * interview round has its scorecard), every card joined to its candidate and
 * score in one query, and the last-changed timestamp; counts per stage and
 * the inactive count are derived in memory. That keeps the board independent
 * of how many applicants a vacancy has — there is no per-applicant query.</p>
 *
 * <p>Visibility is the applicant list's: {@link JobScreeningFacade} verifies
 * the vacancy is in the viewer's scope (404 otherwise) and resolves effective
 * blind mode. In blind mode a card is labelled "Applicant #n" until the
 * applicant reaches the Onboard stage; names are then shown.</p>
 */
@Service
public class PipelineBoardService {

    private static final String TENANT_ID = "tenantId";
    private static final String JOB_ID = "jobId";

    /**
     * Cards for one vacancy in one query. Row numbers give the blind label its
     * stable arrival order; stage_entered_at is the latest stage-moving event
     * into the current stage (submission counts), falling back to application
     * creation when no event yet exists (legacy rows).
     */
    private static final String SCORE_EXPR =
            "CASE WHEN ce.id IS NOT NULL AND je.id IS NOT NULL "
                    + "THEN ROUND(GREATEST(0.0, LEAST(1.0, 1.0 - (ce.embedding <=> je.embedding))) * 100)::integer END";

    private static final String CARDS_SQL = """
            WITH numbered AS (
                SELECT a.id, a.candidate_id, a.cv_id, a.created_at, a.review_status, a.status,
                       a.current_stage_id, a.version,
                       row_number() OVER (ORDER BY a.created_at ASC, a.id ASC) AS seq
                FROM applications a
                WHERE a.tenant_id = :tenantId AND a.job_id = :jobId
            )
            SELECT n.id, n.seq, n.created_at, n.review_status, n.status, n.current_stage_id, n.version,
                   c.full_name,
                   %1$s AS overall_score,
                   CASE WHEN ce.id IS NOT NULL AND je.id IS NOT NULL THEN 'SCORED' ELSE 'PENDING' END AS score_status,
                   st.stage_type,
                   (SELECT max(e.created_at)
                      FROM application_stage_events e
                     WHERE e.application_id = n.id
                       AND e.to_stage_id = n.current_stage_id
                       AND e.from_stage_id IS DISTINCT FROM e.to_stage_id) AS stage_entered_at
            FROM numbered n
            JOIN candidates c ON c.id = n.candidate_id
            LEFT JOIN job_embeddings je
              ON je.job_id = :jobId AND je.tenant_id = :tenantId
            LEFT JOIN cv_embeddings ce
              ON ce.cv_id = n.cv_id AND ce.model_version = je.model_version
            LEFT JOIN job_stages st ON st.id = n.current_stage_id AND st.tenant_id = :tenantId
            WHERE CAST(:includeInactive AS boolean)
               OR n.review_status NOT IN ('REJECTED', 'WITHDRAWN')
            ORDER BY %1$s DESC NULLS LAST, n.created_at ASC, n.id ASC
            """.formatted(SCORE_EXPR);

    private static final String INACTIVE_COUNT_SQL = """
            SELECT count(*) FROM applications
            WHERE tenant_id = :tenantId AND job_id = :jobId
              AND review_status IN ('REJECTED', 'WITHDRAWN')
            """;

    private static final String LAST_CHANGED_SQL = """
            SELECT CASE WHEN EXISTS (
                SELECT 1 FROM applications a
                WHERE a.tenant_id = :tenantId AND a.job_id = :jobId)
            THEN greatest(
                (SELECT max(a.updated_at) FROM applications a
                  WHERE a.tenant_id = :tenantId AND a.job_id = :jobId),
                (SELECT max(je.updated_at) FROM job_embeddings je
                  WHERE je.tenant_id = :tenantId AND je.job_id = :jobId),
                (SELECT max(ce.updated_at) FROM cv_embeddings ce
                   JOIN applications a ON a.cv_id = ce.cv_id
                  WHERE a.tenant_id = :tenantId AND a.job_id = :jobId),
                (SELECT max(e.created_at) FROM application_stage_events e
                   JOIN applications a ON a.id = e.application_id
                  WHERE a.tenant_id = :tenantId AND a.job_id = :jobId))
            END
            """;

    private final JobScreeningFacade facades;
    private final JobStageRepository stageRepository;
    private final StageScorecards scorecards;
    private final NamedParameterJdbcTemplate jdbc;

    public PipelineBoardService(JobScreeningFacade facades, JobStageRepository stageRepository,
                                StageScorecards scorecards, NamedParameterJdbcTemplate jdbc) {
        this.facades = facades;
        this.stageRepository = stageRepository;
        this.scorecards = scorecards;
        this.jdbc = jdbc;
    }

    /**
     * @param includeInactive whether rejected and withdrawn cards are returned too
     * @throws ResourceNotFoundException (404) the vacancy is missing, another company's, or outside the viewer's scope
     */
    @Transactional(readOnly = true)
    public PipelineBoard board(VacancyViewer viewer, UUID jobId, boolean includeInactive) {
        VacancyScreeningView view = facades.requireReadableForApplications(viewer, jobId);
        UUID tenantId = viewer.tenantId();
        List<JobStage> stages = stageRepository.findAllByJobIdOrderByPositionAsc(jobId);
        Set<UUID> definedScorecards = scorecards.definedStageIds(jobId);

        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue(TENANT_ID, tenantId)
                .addValue(JOB_ID, jobId)
                .addValue("includeInactive", includeInactive);
        List<PipelineBoard.Card> cards = jdbc.query(CARDS_SQL, params, (rs, index) -> card(rs, view));

        Map<UUID, Integer> activeCounts = new HashMap<>();
        for (PipelineBoard.Card card : cards) {
            if (card.stageId() != null && isActive(card.reviewStatus())) {
                activeCounts.merge(card.stageId(), 1, Integer::sum);
            }
        }
        List<PipelineBoard.Column> columns = new ArrayList<>();
        for (JobStage stage : stages) {
            Boolean scorecardDefined = stage.getStageType() == StageType.INTERVIEW
                    ? definedScorecards.contains(stage.getId())
                    : null;
            columns.add(new PipelineBoard.Column(stage.getId(), stage.getName(), stage.getStageType().name(),
                    stage.getPosition(), activeCounts.getOrDefault(stage.getId(), 0), scorecardDefined));
        }

        Long inactive = jdbc.queryForObject(INACTIVE_COUNT_SQL,
                new MapSqlParameterSource().addValue(TENANT_ID, tenantId).addValue(JOB_ID, jobId), Long.class);
        Instant lastChangedAt = lastChanged(viewer.tenantId(), jobId);
        return new PipelineBoard(jobId, view.blindModeActive(), thresholds(view), lastChangedAt, columns, cards,
                inactive == null ? 0 : inactive);
    }

    private static PipelineBoard.Card card(ResultSet rs, VacancyScreeningView view) throws SQLException {
        UUID stageId = rs.getObject("current_stage_id", UUID.class);
        String stageType = rs.getString("stage_type");
        String fullName = rs.getString("full_name");
        String candidateName = BlindMode.hidesIdentity(view.blindModeActive(), stageType)
                ? BlindMode.applicantLabel(rs.getLong("seq"))
                : fullName;
        Integer score = (Integer) rs.getObject("overall_score");
        String scoreStatus = rs.getString("score_status");
        Timestamp appliedAt = rs.getTimestamp("created_at");
        Timestamp enteredAt = rs.getTimestamp("stage_entered_at");
        Instant stageEnteredAt = enteredAt == null ? null : enteredAt.toInstant();
        if (stageEnteredAt == null && stageId != null) {
            stageEnteredAt = appliedAt.toInstant();
        }
        return new PipelineBoard.Card(
                rs.getObject("id", UUID.class),
                candidateName,
                score,
                scoreStatus == null ? "PENDING" : scoreStatus,
                ReviewStatus.valueOf(rs.getString("review_status")),
                rs.getString("status"),
                appliedAt.toInstant(),
                stageId,
                rs.getLong("version"),
                null,
                stageEnteredAt);
    }

    private static boolean isActive(ReviewStatus status) {
        return status != ReviewStatus.REJECTED && status != ReviewStatus.WITHDRAWN;
    }

    private static ApplicantPage.Thresholds thresholds(VacancyScreeningView view) {
        if (view.autoThreshold() != null && view.manualThreshold() != null) {
            return new ApplicantPage.Thresholds(view.autoThreshold(), view.manualThreshold(), true);
        }
        return new ApplicantPage.Thresholds(ScreeningBands.DEFAULT_AUTO, ScreeningBands.DEFAULT_MANUAL, false);
    }

    private Instant lastChanged(UUID tenantId, UUID jobId) {
        Timestamp at = jdbc.queryForObject(LAST_CHANGED_SQL,
                new MapSqlParameterSource().addValue(TENANT_ID, tenantId).addValue(JOB_ID, jobId), Timestamp.class);
        return at == null ? null : at.toInstant();
    }
}
