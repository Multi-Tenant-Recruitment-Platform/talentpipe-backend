package com.talentpipe.demo;

import static org.assertj.core.api.Assertions.assertThat;

import com.talentpipe.job.dto.IdealMatchingRequest;
import com.talentpipe.job.dto.JobVacancyRequest;
import com.talentpipe.job.dto.MatchingCriterionRequest;
import com.talentpipe.job.entity.MatchingCategory;
import com.talentpipe.job.entity.MatchingRequirement;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class DemoVacancyTest {

    @Test
    void toRequest_preservesIdealMatchingConfiguration() {
        IdealMatchingRequest matching = new IdealMatchingRequest(
                true,
                com.talentpipe.job.entity.IdealPersonMode.EXTRA_SCORE,
                List.of(new MatchingCriterionRequest(
                        MatchingCategory.TECHNICAL_SKILL, "Java", 100, MatchingRequirement.MUST_HAVE)),
                List.of("Computer Science"),
                List.of());
        UUID templateId = UUID.randomUUID();

        JobVacancyRequest request = DemoVacancy.live("Senior Backend Engineer", 5)
                .tools("Docker", "Git")
                .switches(true, true)
                .idealMatching(matching)
                .toRequest(LocalDate.of(2026, 11, 20), templateId);

        assertThat(request.idealMatching()).isEqualTo(matching);
        assertThat(request.toolsAndTechnologies()).containsExactly("Docker", "Git");
        assertThat(request.aiScreeningEnabled()).isTrue();
    }
}
