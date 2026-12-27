package com.talentpipe.job.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import com.talentpipe.common.exception.BusinessRuleException;
import com.talentpipe.job.VacancyFixtures;
import com.talentpipe.job.entity.JobVacancy;
import com.talentpipe.job.service.VacancyMatchGate.MatchableVacancy;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class VacancyMatchGateTest {

    private static final UUID TENANT_ID = UUID.randomUUID();
    private static final UUID USER_ID = UUID.randomUUID();
    private static final VacancyViewer VIEWER = new VacancyViewer(TENANT_ID, USER_ID, true);

    @Mock
    private VacancyAccess vacancyAccess;

    @InjectMocks
    private VacancyMatchGate gate;

    @Test
    void requirePublished_returnsMatchableVacancyWhenPublished() {
        JobVacancy published = VacancyFixtures.published(TENANT_ID);
        when(vacancyAccess.require(VIEWER, published.getId())).thenReturn(published);

        MatchableVacancy result = gate.requirePublished(VIEWER, published.getId());

        assertThat(result).isEqualTo(new MatchableVacancy(published.getId(), TENANT_ID));
    }

    @Test
    void requirePublished_rejectsDraftWithUnprocessableRule() {
        JobVacancy draft = VacancyFixtures.draft(TENANT_ID);
        UUID draftId = draft.getId();
        when(vacancyAccess.require(VIEWER, draftId)).thenReturn(draft);

        assertThatThrownBy(() -> gate.requirePublished(VIEWER, draftId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage(VacancyMatchGate.ONLY_PUBLISHED_MATCHABLE);
    }
}
