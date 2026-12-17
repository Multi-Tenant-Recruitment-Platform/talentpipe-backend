package com.talentpipe.job.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.talentpipe.job.VacancyFixtures;
import com.talentpipe.job.dto.ScreeningProfileResponse;
import com.talentpipe.job.dto.ScreeningProfileResponse.CriterionWeight;
import com.talentpipe.job.entity.VacancyContent;
import java.util.Arrays;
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
        VacancyContent minimal = withAllBlankFields();
        ScreeningProfileResponse blankTitle = new ScreeningProfileResponse(
                UUID.randomUUID(), false, false, "   ", "", "",
                List.of(), List.of(), List.of(), List.of(), null, null, List.of(), List.of());
        ScreeningProfileResponse shortNamed = new ScreeningProfileResponse(
                UUID.randomUUID(), false, false, "QA", "", "",
                List.of(), List.of(), List.of(), List.of(), null, null, List.of(), List.of());

        assertThat(JobDescriptionFormatter.format(blankTitle, minimal))
                .contains("Open Recruitment Vacancy");
        assertThat(JobDescriptionFormatter.format(shortNamed, minimal))
                .contains("Position: QA");

        VacancyContent sparseContent = withExtras(
                VacancyFixtures.blank().title("Sparse").build(),
                null,
                "Note");
        ScreeningProfileResponse sparseProfile = new ScreeningProfileResponse(
                UUID.randomUUID(), true, false, "Sparse", "   ", "   ",
                List.of(), null, List.of(" ", ""), Arrays.asList("Git", " ", null),
                null, null, null, List.of());
        assertThat(JobDescriptionFormatter.format(sparseProfile, sparseContent))
                .contains("- Git")
                .doesNotContain("Certifications:")
                .doesNotContain("Must-Have Weighted Skills:");

        String exactPrefix = "Role: Architect\n\nJob Description:\n";
        int padCount = JobDescriptionFormatter.MAX_LENGTH - 1 - exactPrefix.length();
        String hugeBody = "A".repeat(padCount) + "\uD83D\uDE80extra";
        VacancyContent longContent = withAllBlankFields();
        ScreeningProfileResponse longProfile = new ScreeningProfileResponse(
                UUID.randomUUID(), false, false, "Architect", "", hugeBody,
                List.of(), List.of(), List.of(), List.of(), null, null, List.of(), List.of());

        String maxBounded = JobDescriptionFormatter.format(longProfile, longContent);
        assertThat(maxBounded).hasSize(JobDescriptionFormatter.MAX_LENGTH - 1);
        assertThat(Character.isHighSurrogate(maxBounded.charAt(maxBounded.length() - 1))).isFalse();
    }

    private static VacancyContent withAllBlankFields() {
        return new VacancyContent(
                " ", null, 1, null, null, null, null,
                null, null, null, null, null, null,
                null, null, null, null, null,
                null, null, null, null, null,
                null, null, null, null, null, null, null, null);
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
