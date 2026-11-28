package com.talentpipe.job.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.talentpipe.job.VacancyFixtures;
import com.talentpipe.job.dto.ScreeningProfileResponse;
import com.talentpipe.job.dto.ScreeningProfileResponse.CriterionWeight;
import com.talentpipe.job.entity.VacancyContent;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class JobDescriptionFormatterTest {

    @Test
    void formatsWeightedMustHavesToolsAndDegreesWhenIdealMatchingEnabled() {
        VacancyContent base = VacancyFixtures.complete()
                .toolsAndTechnologies(List.of("Docker", "Git"))
                .build();
        VacancyContent content = withExtras(base, List.of(), "Strong ownership mindset.");
        ScreeningProfileResponse profile = new ScreeningProfileResponse(
                UUID.randomUUID(), true, true,
                "Senior Backend Engineer",
                "Lead platform APIs.",
                "Own core microservices.",
                List.of(new CriterionWeight("Java", 0.6), new CriterionWeight("Kafka", 0.4)),
                List.of("Java"),
                List.of("Kafka"),
                List.of("Docker", "Git"),
                5,
                "Bachelor’s degree",
                List.of("Computer Science"),
                List.of("AWS Certified Developer"));

        String formatted = JobDescriptionFormatter.format(profile, content);

        assertThat(formatted)
                .contains("Role: Senior Backend Engineer")
                .contains("Must-Have Weighted Skills:")
                .contains("- Java")
                .contains("Preferred Weighted Skills:")
                .contains("- Kafka")
                .contains("Tools and Technologies:")
                .contains("- Docker")
                .contains("Accepted Degree Types:")
                .contains("- Computer Science")
                .contains("Nice-to-Have Certifications:")
                .contains("- AWS Certified Developer")
                .contains("Other Requirements:\nStrong ownership mindset.");
    }

    @Test
    void formatsAllUnweightedVacancyRequirementsWhenIdealMatchingDisabled() {
        VacancyContent base = VacancyFixtures.complete()
                .requiredSkills(List.of("Java", "PostgreSQL"))
                .preferredSkills(List.of("Redis"))
                .toolsAndTechnologies(List.of("Terraform"))
                .build();
        VacancyContent content = withExtras(base, List.of("CKAD"), null);
        ScreeningProfileResponse profile = new ScreeningProfileResponse(
                UUID.randomUUID(), false, false,
                "Platform Engineer",
                "Build cloud infra.",
                "Operate Kubernetes clusters.",
                List.of(),
                List.of(),
                List.of(),
                List.of("Terraform"),
                4,
                "Bachelor’s degree",
                List.of(),
                List.of());

        String formatted = JobDescriptionFormatter.format(profile, content);

        assertThat(formatted)
                .contains("Required Skills:")
                .contains("- Java")
                .contains("- PostgreSQL")
                .contains("Preferred Skills:")
                .contains("- Redis")
                .contains("Tools and Technologies:")
                .contains("- Terraform")
                .contains("Certifications:")
                .contains("- CKAD")
                .contains("Language Requirements:")
                .doesNotContain("Must-Have Weighted Skills");
    }

    @Test
    void enforcesPythonPayloadMinAndMaxLengthBounds() {
        VacancyContent shortContent = VacancyFixtures.blank().title("QA").build();
        ScreeningProfileResponse shortProfile = new ScreeningProfileResponse(
                UUID.randomUUID(), false, false, "", "", "",
                List.of(), List.of(), List.of(), List.of(), null, null, List.of(), List.of());

        String minBounded = JobDescriptionFormatter.format(shortProfile, shortContent);
        assertThat(minBounded.length()).isGreaterThanOrEqualTo(JobDescriptionFormatter.MIN_LENGTH);

        String hugeBody = "A".repeat(14_995) + "\uD83D\uDE80extra";
        VacancyContent longContent = VacancyFixtures.complete().jobDescription(hugeBody).build();
        ScreeningProfileResponse longProfile = new ScreeningProfileResponse(
                UUID.randomUUID(), false, false, "Architect", "Summary", hugeBody,
                List.of(), List.of(), List.of(), List.of(), 5, "Bachelor’s degree", List.of(), List.of());

        String maxBounded = JobDescriptionFormatter.format(longProfile, longContent);
        assertThat(maxBounded.length()).isLessThanOrEqualTo(JobDescriptionFormatter.MAX_LENGTH);
        assertThat(Character.isHighSurrogate(maxBounded.charAt(maxBounded.length() - 1))).isFalse();
    }

    private static VacancyContent withExtras(VacancyContent base,
                                             List<String> certifications,
                                             String otherRequirements) {
        return new VacancyContent(
                base.title(), base.department(), base.openings(), base.employmentType(),
                base.workplaceType(), base.location(), base.applicationDeadline(),
                base.jobSummary(), base.jobDescription(), base.keyResponsibilities(),
                base.requiredSkills(), base.preferredSkills(), base.toolsAndTechnologies(),
                base.minimumExperienceYears(), base.education(), certifications,
                base.languageRequirements(), otherRequirements,
                base.salaryMin(), base.salaryMax(), base.currency(), base.payPeriod(), base.benefits(),
                base.workingDays(), base.workingHours(), base.shiftType(), base.expectedHoursPerWeek(),
                base.assignedRecruiterId(), base.hiringManagerId(), base.recruitmentPipelineId(),
                base.screeningQuestions());
    }
}
