package com.talentpipe.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.talentpipe.common.exception.BusinessRuleException;
import com.talentpipe.common.exception.ScorecardRequiredException;
import com.talentpipe.job.entity.JobStage;
import com.talentpipe.job.repository.InterviewScorecardRepository;
import com.talentpipe.pipeline.entity.StageType;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/** The one check every move into an interview round goes through. */
class StageScorecardsTest {

    private final InterviewScorecardRepository repository = mock(InterviewScorecardRepository.class);
    private final StageScorecards scorecards = new StageScorecards(repository);

    @Test
    void anInterviewRoundWithItsScorecard_isDefined_andMayBeEntered() {
        JobStage round = stage(StageType.INTERVIEW);
        when(repository.existsByJobStageId(round.getId())).thenReturn(true);

        assertThat(scorecards.isDefinedFor(round)).isTrue();
        assertThatCode(() -> scorecards.requireDefinedBeforeEntering(round)).doesNotThrowAnyException();
    }

    @Test
    void anInterviewRoundWithoutOne_isRefused_withTheAgreedMessage_andItsStage() {
        JobStage round = stage(StageType.INTERVIEW);
        when(repository.existsByJobStageId(round.getId())).thenReturn(false);

        assertThat(scorecards.isDefinedFor(round)).isFalse();
        assertThatThrownBy(() -> scorecards.requireDefinedBeforeEntering(round))
                .isInstanceOf(ScorecardRequiredException.class)
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("The scorecard for this interview has not been defined yet; "
                        + "please define it before advancing candidates to the interview stage.")
                .satisfies(ex -> assertThat(((ScorecardRequiredException) ex).getStageId()).isEqualTo(round.getId()));
    }

    @Test
    void otherStages_neverHaveAScorecard_butMayAlwaysBeEntered() {
        JobStage screening = stage(StageType.SCREENING);

        assertThat(scorecards.isDefinedFor(screening)).isFalse();
        assertThat(scorecards.isDefinedFor(null)).isFalse();
        assertThatCode(() -> scorecards.requireDefinedBeforeEntering(screening)).doesNotThrowAnyException();
        assertThatCode(() -> scorecards.requireDefinedBeforeEntering(null)).doesNotThrowAnyException();
        verify(repository, never()).existsByJobStageId(any());
    }

    private static JobStage stage(StageType type) {
        JobStage stage = new JobStage(UUID.randomUUID(), UUID.randomUUID(), 1, type, "Round", null);
        ReflectionTestUtils.setField(stage, "id", UUID.randomUUID());
        return stage;
    }
}
