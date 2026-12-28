package com.talentpipe.matching;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import com.talentpipe.common.exception.InvalidRequestException;
import com.talentpipe.common.exception.ResourceNotFoundException;
import com.talentpipe.job.service.VacancyMatchGate;
import com.talentpipe.job.service.VacancyMatchGate.MatchableVacancy;
import com.talentpipe.job.service.VacancyViewer;
import com.talentpipe.matching.dto.CvJobMatchListResponse;
import com.talentpipe.matching.dto.CvJobMatchResponse;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class CvJobMatchingFacadeTest {

    private static final UUID TENANT_ID = UUID.randomUUID();
    private static final UUID USER_ID = UUID.randomUUID();
    private static final UUID JOB_ID = UUID.randomUUID();
    private static final UUID CV_ID = UUID.randomUUID();
    private static final UUID CANDIDATE_ID = UUID.randomUUID();
    private static final VacancyViewer VIEWER = new VacancyViewer(TENANT_ID, USER_ID, true);

    @Mock
    private VacancyMatchGate vacancyMatchGate;

    @Mock
    private SimilarityQueryPort similarityQueryPort;

    @InjectMocks
    private CvJobMatchingFacade facade;

    @Test
    void matchScore_clampsAndRejectsNonFinite() {
        assertThat(MatchScore.of(1.25).value()).isEqualTo(1.0);
        assertThat(MatchScore.of(-0.4).value()).isEqualTo(0.0);
        assertThat(MatchScore.of(0.73).value()).isEqualTo(0.73);
        assertThatThrownBy(() -> MatchScore.of(Double.NaN))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void matchSource_mapsEligibilityFlags() {
        assertThat(CvMatchSource.fromFlags(true, true)).isEqualTo(CvMatchSource.BOTH);
        assertThat(CvMatchSource.fromFlags(true, false)).isEqualTo(CvMatchSource.APPLICANT);
        assertThat(CvMatchSource.fromFlags(false, true)).isEqualTo(CvMatchSource.TALENT_POOL);
        assertThatThrownBy(() -> CvMatchSource.fromFlags(false, false))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rankCvs_capsLimitAtHundredAndValidatesMinimum() {
        CvJobMatchResponse match = sampleMatch(0.91);
        when(vacancyMatchGate.requirePublished(VIEWER, JOB_ID))
                .thenReturn(new MatchableVacancy(JOB_ID, TENANT_ID));
        when(similarityQueryPort.rankEligible(TENANT_ID, JOB_ID, CvJobMatchingFacade.MAX_LIMIT))
                .thenReturn(List.of(match));

        CvJobMatchListResponse response = facade.rankCvs(VIEWER, JOB_ID, 500);

        assertThat(response.jobId()).isEqualTo(JOB_ID);
        assertThat(response.matches()).containsExactly(match);
        assertThatThrownBy(() -> facade.rankCvs(VIEWER, JOB_ID, 0))
                .isInstanceOf(InvalidRequestException.class);
    }

    @Test
    void compareCv_returnsMatchOrThrowsNotFound() {
        CvJobMatchResponse match = sampleMatch(0.84);
        when(vacancyMatchGate.requirePublished(VIEWER, JOB_ID))
                .thenReturn(new MatchableVacancy(JOB_ID, TENANT_ID));
        when(similarityQueryPort.compareEligible(TENANT_ID, JOB_ID, CV_ID))
                .thenReturn(Optional.of(match))
                .thenReturn(Optional.empty());

        assertThat(facade.compareCv(VIEWER, JOB_ID, CV_ID)).isEqualTo(match);
        assertThatThrownBy(() -> facade.compareCv(VIEWER, JOB_ID, CV_ID))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void compareForTenant_returnsOptionalScore() {
        when(similarityQueryPort.compareEligible(TENANT_ID, JOB_ID, CV_ID))
                .thenReturn(Optional.of(sampleMatch(0.55)));

        assertThat(facade.compareForTenant(TENANT_ID, JOB_ID, CV_ID))
                .contains(MatchScore.of(0.55));
    }

    private static CvJobMatchResponse sampleMatch(double score) {
        return new CvJobMatchResponse(
                JOB_ID, CV_ID, CANDIDATE_ID, score, score, "gemini-embedding-001",
                CvMatchSource.APPLICANT, List.of("Java"), List.of());
    }
}
