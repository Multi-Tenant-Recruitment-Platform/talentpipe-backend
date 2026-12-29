package com.talentpipe.job.service;

import com.talentpipe.common.exception.BusinessRuleException;
import com.talentpipe.common.exception.InvalidRequestException;
import com.talentpipe.common.util.HtmlSanitizer;
import org.springframework.beans.factory.annotation.Autowired;
import com.talentpipe.common.exception.ResourceNotFoundException;
import com.talentpipe.job.dto.ScorecardRequest;
import com.talentpipe.job.dto.ScorecardResponse;
import com.talentpipe.job.dto.ScorecardSummary;
import com.talentpipe.job.entity.InterviewScorecard;
import com.talentpipe.job.entity.InterviewScorecardCriterion;
import com.talentpipe.job.entity.JobStage;
import com.talentpipe.job.entity.JobVacancy;
import com.talentpipe.job.entity.VacancyStatus;
import com.talentpipe.job.repository.InterviewScorecardCriterionRepository;
import com.talentpipe.job.repository.InterviewScorecardRepository;
import com.talentpipe.job.repository.JobStageRepository;
import com.talentpipe.pipeline.entity.StageType;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The scorecards of a vacancy's interview rounds (V32, S8-FS1.1).
 *
 * <p>Anyone who may see the vacancy may read its scorecards; the controller
 * lets only those who manage vacancies or schedule interviews save one. A
 * vacancy the caller may not see, another company's included, answers 404, as
 * does a stage that is not the vacancy's. Scorecards stay editable until the
 * vacancy is archived: a closed vacancy is still interviewing.</p>
 *
 * <p>Whether a round may take candidates is asked through
 * {@code StageScorecards} in the application module.</p>
 */
@Service
public class InterviewScorecardService {

    static final String NOT_AN_INTERVIEW_ROUND = "Scorecards can only be added to interview stages.";
    static final String ARCHIVED = "This vacancy is archived, so its scorecards can no longer be changed.";
    private static final String STAGE_NOT_FOUND = "Stage not found";

    private final VacancyAccess access;
    private final JobStageRepository stages;
    private final InterviewScorecardRepository scorecards;
    private final InterviewScorecardCriterionRepository criteria;
    private final HtmlSanitizer htmlSanitizer;

    @Autowired
    public InterviewScorecardService(VacancyAccess access, JobStageRepository stages,
                                     InterviewScorecardRepository scorecards,
                                     InterviewScorecardCriterionRepository criteria,
                                     HtmlSanitizer htmlSanitizer) {
        this.access = access;
        this.stages = stages;
        this.scorecards = scorecards;
        this.criteria = criteria;
        this.htmlSanitizer = htmlSanitizer;
    }

    public InterviewScorecardService(VacancyAccess access, JobStageRepository stages,
                                     InterviewScorecardRepository scorecards,
                                     InterviewScorecardCriterionRepository criteria) {
        this(access, stages, scorecards, criteria, new HtmlSanitizer());
    }

    // ------------------------------------------------------------------ reads

    /**
     * Every interview round of the vacancy in pipeline order, and whether it
     * has its scorecard. Other stages are left out: they never have one.
     *
     * @throws ResourceNotFoundException (404) the vacancy is not the viewer's to see
     */
    @Transactional(readOnly = true)
    public List<ScorecardSummary> list(VacancyViewer viewer, UUID vacancyId) {
        JobVacancy vacancy = access.require(viewer, vacancyId);
        Map<UUID, InterviewScorecard> byStage = scorecards.findAllByJobId(vacancy.getId()).stream()
                .collect(Collectors.toMap(InterviewScorecard::getJobStageId, Function.identity()));
        Map<UUID, Long> counts = byStage.isEmpty() ? Map.of()
                : criteria.findAllByScorecardIdIn(byStage.values().stream().map(InterviewScorecard::getId).toList())
                        .stream()
                        .collect(Collectors.groupingBy(InterviewScorecardCriterion::getScorecardId,
                                Collectors.counting()));
        return stages.findAllByJobIdOrderByPositionAsc(vacancy.getId()).stream()
                .filter(stage -> stage.getStageType() == StageType.INTERVIEW)
                .map(round -> {
                    InterviewScorecard scorecard = byStage.get(round.getId());
                    int count = scorecard == null ? 0 : counts.getOrDefault(scorecard.getId(), 0L).intValue();
                    return new ScorecardSummary(round.getId(), round.getName(), round.getPosition(), count > 0,
                            count);
                })
                .toList();
    }

    /**
     * One interview round's scorecard; no criteria when none is defined yet.
     *
     * @throws ResourceNotFoundException (404) the vacancy is not the viewer's to see, or the stage is not its
     * @throws BusinessRuleException     (422) the stage is not an interview round
     */
    @Transactional(readOnly = true)
    public ScorecardResponse get(VacancyViewer viewer, UUID vacancyId, UUID stageId) {
        JobVacancy vacancy = access.require(viewer, vacancyId);
        JobStage round = interviewRound(vacancy, stageId);
        return scorecards.findByJobStageId(round.getId())
                .map(scorecard -> describe(round, scorecard))
                .orElseGet(() -> new ScorecardResponse(round.getId(), round.getName(), InterviewScorecard.MAX_SCORE,
                        List.of(), null));
    }

    // ----------------------------------------------------------------- writes

    /**
     * Replaces one interview round's scorecard with the criteria given, in
     * their order, creating it if the round had none. Names and guidance are
     * trimmed; blank guidance is stored as none. The request has already been
     * validated: 1 to 20 criteria, named, with different names.
     *
     * @throws ResourceNotFoundException (404) as {@link #get}
     * @throws BusinessRuleException     (422) not an interview round, or the vacancy is archived
     */
    @Transactional
    public ScorecardResponse replace(VacancyViewer viewer, UUID vacancyId, UUID stageId, ScorecardRequest request) {
        JobVacancy vacancy = access.require(viewer, vacancyId);
        JobStage round = interviewRound(vacancy, stageId);
        if (vacancy.getStatus() == VacancyStatus.ARCHIVED) {
            throw new BusinessRuleException(ARCHIVED);
        }

        Instant now = Instant.now();
        InterviewScorecard scorecard = scorecards.findByJobStageId(round.getId())
                .map(existing -> {
                    existing.revisedBy(viewer.userId(), now);
                    return existing;
                })
                .orElseGet(() -> new InterviewScorecard(round, viewer.userId(), now));
        scorecard = scorecards.saveAndFlush(scorecard);

        criteria.deleteAllOfScorecard(scorecard.getId());
        List<InterviewScorecardCriterion> rows = new ArrayList<>();
        List<ScorecardRequest.Criterion> wanted = request.criteria();
        for (int position = 0; position < wanted.size(); position++) {
            ScorecardRequest.Criterion criterion = wanted.get(position);
            String cleanName = sanitizeName(criterion.name());
            rows.add(new InterviewScorecardCriterion(scorecard, position, cleanName, guidanceOf(criterion)));
        }
        criteria.saveAllAndFlush(rows);
        return describe(round, scorecard);
    }

    // ---------------------------------------------------------------- helpers

    private JobStage interviewRound(JobVacancy vacancy, UUID stageId) {
        JobStage stage = stages.findById(stageId)
                .filter(found -> found.getJobId().equals(vacancy.getId()))
                .orElseThrow(() -> new ResourceNotFoundException(STAGE_NOT_FOUND));
        if (stage.getStageType() != StageType.INTERVIEW) {
            throw new BusinessRuleException(NOT_AN_INTERVIEW_ROUND);
        }
        return stage;
    }

    private ScorecardResponse describe(JobStage round, InterviewScorecard scorecard) {
        List<ScorecardResponse.Criterion> rows = criteria.findAllByScorecardIdOrderByPositionAsc(scorecard.getId())
                .stream()
                .map(row -> new ScorecardResponse.Criterion(row.getId(), row.getPosition(), row.getName(),
                        row.getGuidance(), row.getMaxScore()))
                .toList();
        return new ScorecardResponse(round.getId(), round.getName(), InterviewScorecard.MAX_SCORE, rows,
                scorecard.getUpdatedAt());
    }

    private String sanitizeName(String raw) {
        String sanitized = htmlSanitizer.sanitize(raw);
        String trimmed = sanitized == null ? "" : sanitized.trim();
        if (trimmed.isEmpty()) {
            throw new InvalidRequestException("Criterion name must contain valid text characters.");
        }
        return trimmed;
    }

    private String guidanceOf(ScorecardRequest.Criterion criterion) {
        String guidance = criterion.guidance();
        if (guidance == null || guidance.isBlank()) {
            return null;
        }
        String sanitized = htmlSanitizer.sanitize(guidance);
        String trimmed = sanitized == null ? "" : sanitized.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
