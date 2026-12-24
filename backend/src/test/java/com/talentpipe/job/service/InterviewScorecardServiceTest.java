package com.talentpipe.job.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.talentpipe.common.exception.BusinessRuleException;
import com.talentpipe.common.exception.ResourceNotFoundException;
import com.talentpipe.job.VacancyFixtures;
import com.talentpipe.job.dto.ScorecardRequest;
import com.talentpipe.job.dto.ScorecardResponse;
import com.talentpipe.job.dto.ScorecardSummary;
import com.talentpipe.job.entity.InterviewScorecard;
import com.talentpipe.job.entity.InterviewScorecardCriterion;
import com.talentpipe.job.entity.JobStage;
import com.talentpipe.job.entity.JobVacancy;
import com.talentpipe.job.repository.InterviewScorecardCriterionRepository;
import com.talentpipe.job.repository.InterviewScorecardRepository;
import com.talentpipe.job.repository.JobStageRepository;
import com.talentpipe.pipeline.entity.StageType;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * Unit tests for interview scorecards: which stages may have one, who sees
 * them, and how a scorecard is replaced and read back.
 */
@ExtendWith(MockitoExtension.class)
class InterviewScorecardServiceTest {

    private static final UUID TENANT = UUID.randomUUID();
    private static final UUID ACTOR = UUID.randomUUID();
    private static final VacancyViewer VIEWER = new VacancyViewer(TENANT, ACTOR, true);

    @Mock
    private VacancyAccess access;
    @Mock
    private JobStageRepository stages;
    @Mock
    private InterviewScorecardRepository scorecards;
    @Mock
    private InterviewScorecardCriterionRepository criteria;
    @Captor
    private ArgumentCaptor<List<InterviewScorecardCriterion>> savedCriteria;

    private InterviewScorecardService service;
    private JobVacancy vacancy;
    private JobStage screening;
    private JobStage technical;
    private JobStage finalRound;

    @BeforeEach
    void setUp() {
        service = new InterviewScorecardService(access, stages, scorecards, criteria);
        vacancy = VacancyFixtures.publishedOnPipeline(TENANT);
        lenient().when(access.require(VIEWER, vacancy.getId())).thenReturn(vacancy);
        screening = stage(1, StageType.SCREENING, "AI screening");
        technical = stage(2, StageType.INTERVIEW, "Technical interview");
        finalRound = stage(3, StageType.INTERVIEW, "Final interview");
        lenient().when(stages.findAllByJobIdOrderByPositionAsc(vacancy.getId()))
                .thenReturn(List.of(screening, technical, finalRound));
        lenient().when(stages.findById(any())).thenReturn(Optional.empty());
        for (JobStage stage : List.of(screening, technical, finalRound)) {
            lenient().when(stages.findById(stage.getId())).thenReturn(Optional.of(stage));
        }
        // What the database does on save: it hands back the row, with an id when it is new.
        lenient().when(scorecards.saveAndFlush(any())).thenAnswer(call -> {
            InterviewScorecard scorecard = call.getArgument(0);
            if (scorecard.getId() == null) {
                ReflectionTestUtils.setField(scorecard, "id", UUID.randomUUID());
            }
            return scorecard;
        });
    }

    // ------------------------------------------------------------------- list

    @Test
    void list_namesOnlyTheInterviewRounds_inOrder_andWhichAreDefined() {
        InterviewScorecard defined = scorecardFor(technical);
        when(scorecards.findAllByJobId(vacancy.getId())).thenReturn(List.of(defined));
        when(criteria.findAllByScorecardIdIn(anyCollection())).thenReturn(List.of(
                criterion(defined, 0, "Problem solving"), criterion(defined, 1, "Communication")));

        List<ScorecardSummary> rounds = service.list(VIEWER, vacancy.getId());

        assertThat(rounds).containsExactly(
                new ScorecardSummary(technical.getId(), "Technical interview", 2, true, 2),
                new ScorecardSummary(finalRound.getId(), "Final interview", 3, false, 0));
    }

    @Test
    void list_withNoScorecardsYet_saysEveryRoundIsMissing_withoutCountingCriteria() {
        when(scorecards.findAllByJobId(vacancy.getId())).thenReturn(List.of());

        assertThat(service.list(VIEWER, vacancy.getId()))
                .extracting(ScorecardSummary::defined)
                .containsExactly(false, false);
        verify(criteria, never()).findAllByScorecardIdIn(anyCollection());
    }

    @Test
    void list_ofAVacancyTheViewerMayNotSee_isNotFound() {
        UUID elsewhere = UUID.randomUUID();
        when(access.require(VIEWER, elsewhere)).thenThrow(new ResourceNotFoundException("Vacancy not found"));

        assertThatThrownBy(() -> service.list(VIEWER, elsewhere)).isInstanceOf(ResourceNotFoundException.class);
    }

    // -------------------------------------------------------------------- get

    @Test
    void get_aRoundWithoutAScorecard_hasNoCriteria() {
        when(scorecards.findByJobStageId(technical.getId())).thenReturn(Optional.empty());

        ScorecardResponse scorecard = service.get(VIEWER, vacancy.getId(), technical.getId());

        assertThat(scorecard.stageName()).isEqualTo("Technical interview");
        assertThat(scorecard.maxScore()).isEqualTo(10);
        assertThat(scorecard.criteria()).isEmpty();
        assertThat(scorecard.updatedAt()).isNull();
    }

    @Test
    void get_readsTheCriteriaInOrder_eachOutOfTen() {
        InterviewScorecard defined = scorecardFor(technical);
        when(scorecards.findByJobStageId(technical.getId())).thenReturn(Optional.of(defined));
        when(criteria.findAllByScorecardIdOrderByPositionAsc(defined.getId())).thenReturn(List.of(
                criterion(defined, 0, "Problem solving"), criterion(defined, 1, "Communication")));

        ScorecardResponse scorecard = service.get(VIEWER, vacancy.getId(), technical.getId());

        assertThat(scorecard.criteria()).extracting(ScorecardResponse.Criterion::name)
                .containsExactly("Problem solving", "Communication");
        assertThat(scorecard.criteria()).extracting(ScorecardResponse.Criterion::maxScore).containsOnly(10);
        assertThat(scorecard.updatedAt()).isNotNull();
    }

    @Test
    void aStageThatIsNotAnInterview_cannotHaveAScorecard() {
        UUID vacancyId = vacancy.getId();
        UUID screeningId = screening.getId();
        ScorecardRequest request = request("Communication");

        assertThatThrownBy(() -> service.get(VIEWER, vacancyId, screeningId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("Scorecards can only be added to interview stages.");
        assertThatThrownBy(() -> service.replace(VIEWER, vacancyId, screeningId, request))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage(InterviewScorecardService.NOT_AN_INTERVIEW_ROUND);
        verify(scorecards, never()).saveAndFlush(any());
    }

    @Test
    void aStageOfAnotherVacancy_isNotFound() {
        JobStage elsewhere = new JobStage(TENANT, UUID.randomUUID(), 2, StageType.INTERVIEW, "Other", 70);
        ReflectionTestUtils.setField(elsewhere, "id", UUID.randomUUID());
        when(stages.findById(elsewhere.getId())).thenReturn(Optional.of(elsewhere));
        UUID vacancyId = vacancy.getId();
        UUID elsewhereId = elsewhere.getId();
        UUID unknownId = UUID.randomUUID();

        assertThatThrownBy(() -> service.get(VIEWER, vacancyId, elsewhereId))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.get(VIEWER, vacancyId, unknownId))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    // ---------------------------------------------------------------- replace

    @Test
    void replace_createsTheScorecard_withTrimmedCriteriaInTheOrderGiven() {
        when(scorecards.findByJobStageId(technical.getId())).thenReturn(Optional.empty());

        service.replace(VIEWER, vacancy.getId(), technical.getId(), new ScorecardRequest(List.of(
                new ScorecardRequest.Criterion("  Problem solving ", "  Breaks the problem down  ", null),
                new ScorecardRequest.Criterion("Communication", "   ", 10))));

        ArgumentCaptor<InterviewScorecard> created = ArgumentCaptor.forClass(InterviewScorecard.class);
        verify(scorecards).saveAndFlush(created.capture());
        assertThat(created.getValue().getJobStageId()).isEqualTo(technical.getId());
        assertThat(created.getValue().getTenantId()).isEqualTo(TENANT);
        assertThat(created.getValue().getCreatedBy()).isEqualTo(ACTOR);

        verify(criteria).saveAllAndFlush(savedCriteria.capture());
        List<InterviewScorecardCriterion> rows = savedCriteria.getValue();
        assertThat(rows).extracting(InterviewScorecardCriterion::getPosition).containsExactly(0, 1);
        assertThat(rows).extracting(InterviewScorecardCriterion::getName)
                .containsExactly("Problem solving", "Communication");
        assertThat(rows).extracting(InterviewScorecardCriterion::getGuidance)
                .containsExactly("Breaks the problem down", null);
        assertThat(rows).extracting(InterviewScorecardCriterion::getMaxScore).containsOnly(10);
    }

    @Test
    void replace_anExistingScorecard_clearsItsOldCriteriaFirst_andRecordsWhoChangedIt() {
        InterviewScorecard existing = scorecardFor(technical);
        when(scorecards.findByJobStageId(technical.getId())).thenReturn(Optional.of(existing));
        UUID colleague = UUID.randomUUID();
        VacancyViewer other = new VacancyViewer(TENANT, colleague, true);
        when(access.require(other, vacancy.getId())).thenReturn(vacancy);

        service.replace(other, vacancy.getId(), technical.getId(), request("Teamwork"));

        InOrder order = inOrder(scorecards, criteria);
        order.verify(scorecards).saveAndFlush(existing);
        order.verify(criteria).deleteAllOfScorecard(existing.getId());
        order.verify(criteria).saveAllAndFlush(any());
        assertThat(existing.getUpdatedBy()).isEqualTo(colleague);
        assertThat(existing.getCreatedBy()).isEqualTo(ACTOR);
    }

    @Test
    void anArchivedVacancy_keepsItsScorecards() {
        JobVacancy archived = VacancyFixtures.archived(TENANT);
        JobStage round = new JobStage(TENANT, archived.getId(), 2, StageType.INTERVIEW, "Technical", 70);
        ReflectionTestUtils.setField(round, "id", UUID.randomUUID());
        when(access.require(VIEWER, archived.getId())).thenReturn(archived);
        when(stages.findById(round.getId())).thenReturn(Optional.of(round));
        UUID archivedId = archived.getId();
        UUID roundId = round.getId();
        ScorecardRequest request = request("Teamwork");

        assertThatThrownBy(() -> service.replace(VIEWER, archivedId, roundId, request))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage(InterviewScorecardService.ARCHIVED);
        verify(scorecards, never()).saveAndFlush(any());
    }

    @Test
    void anotherCompanysVacancy_isNotFound_andNothingIsSaved() {
        VacancyViewer outsider = new VacancyViewer(UUID.randomUUID(), UUID.randomUUID(), true);
        when(access.require(outsider, vacancy.getId())).thenThrow(new ResourceNotFoundException("Vacancy not found"));
        UUID vacancyId = vacancy.getId();
        UUID technicalId = technical.getId();
        ScorecardRequest request = request("Teamwork");

        assertThatThrownBy(() -> service.replace(outsider, vacancyId, technicalId, request))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(scorecards, never()).saveAndFlush(any());
        verify(criteria, never()).deleteAllOfScorecard(any());
    }

    // ---------------------------------------------------------------- helpers

    private JobStage stage(int position, StageType type, String name) {
        JobStage stage = new JobStage(TENANT, vacancy.getId(), position, type, name,
                type == StageType.INTERVIEW ? 70 : null);
        ReflectionTestUtils.setField(stage, "id", UUID.randomUUID());
        return stage;
    }

    private static InterviewScorecard scorecardFor(JobStage round) {
        InterviewScorecard scorecard = new InterviewScorecard(round, ACTOR, Instant.parse("2026-12-20T09:00:00Z"));
        ReflectionTestUtils.setField(scorecard, "id", UUID.randomUUID());
        return scorecard;
    }

    private static InterviewScorecardCriterion criterion(InterviewScorecard scorecard, int position, String name) {
        InterviewScorecardCriterion row = new InterviewScorecardCriterion(scorecard, position, name, null);
        ReflectionTestUtils.setField(row, "id", UUID.randomUUID());
        return row;
    }

    private static ScorecardRequest request(String... names) {
        List<ScorecardRequest.Criterion> criteria = new ArrayList<>();
        for (String name : names) {
            criteria.add(new ScorecardRequest.Criterion(name, null, null));
        }
        return new ScorecardRequest(criteria);
    }
}
