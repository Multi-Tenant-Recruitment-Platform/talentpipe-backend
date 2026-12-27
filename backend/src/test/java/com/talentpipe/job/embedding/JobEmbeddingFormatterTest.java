package com.talentpipe.job.embedding;

import static org.assertj.core.api.Assertions.assertThat;

import com.talentpipe.ai.ContentHash;
import com.talentpipe.ai.Sha256ContentHasher;
import com.talentpipe.job.entity.EmploymentType;
import com.talentpipe.job.entity.PayPeriod;
import com.talentpipe.job.entity.ShiftType;
import com.talentpipe.job.entity.VacancyContent;
import com.talentpipe.job.entity.WeekDay;
import com.talentpipe.job.entity.WorkplaceType;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class JobEmbeddingFormatterTest {

    @Test
    void hash_isUnchangedWhenOnlyOperationalFieldsChange() {
        VacancyContent original = content(
                "Backend Engineer",
                List.of("Java", "PostgreSQL"),
                LocalDate.of(2026, 12, 31),
                new BigDecimal("1000"),
                UUID.randomUUID());
        VacancyContent operationalEdit = content(
                "Backend Engineer",
                List.of("Java", "PostgreSQL"),
                LocalDate.of(2027, 2, 15),
                new BigDecimal("2500"),
                UUID.randomUUID());

        ContentHash hashA = Sha256ContentHasher.hash(JobEmbeddingFormatter.format("Technology", original));
        ContentHash hashB = Sha256ContentHasher.hash(JobEmbeddingFormatter.format("Technology", operationalEdit));

        assertThat(hashA).isEqualTo(hashB);
    }

    @Test
    void hash_changesWhenSemanticFieldsChange() {
        VacancyContent javaRole = content(
                "Backend Engineer",
                List.of("Java", "PostgreSQL"),
                LocalDate.of(2026, 12, 31),
                new BigDecimal("1000"),
                UUID.randomUUID());
        VacancyContent pythonRole = content(
                "Backend Engineer",
                List.of("Python", "FastAPI"),
                LocalDate.of(2026, 12, 31),
                new BigDecimal("1000"),
                UUID.randomUUID());

        ContentHash hashA = Sha256ContentHasher.hash(JobEmbeddingFormatter.format("Technology", javaRole));
        ContentHash hashB = Sha256ContentHasher.hash(JobEmbeddingFormatter.format("Technology", pythonRole));

        assertThat(hashA).isNotEqualTo(hashB);
    }

    @Test
    void format_omitsNullAndBlankOptionalFields() {
        VacancyContent sparse = new VacancyContent(
                "Engineer", "  ", 1, null, null,
                null, null, "Build APIs", " ",
                null, List.of("  ", "Java"), List.of(),
                null, null, null, null, null, null,
                null, null, null, null, null,
                null, null, null, null,
                null, null, null, null);

        String formatted = JobEmbeddingFormatter.format(null, sparse);

        assertThat(formatted)
                .contains("Title: Engineer")
                .contains("Summary: Build APIs")
                .contains("Required Skills: Java")
                .doesNotContain("Department:")
                .doesNotContain("Industry:")
                .doesNotContain("Employment Type:")
                .doesNotContain("Preferred Skills:")
                .doesNotContain("Minimum Experience Years:");
    }

    private static VacancyContent content(String title,
                                          List<String> requiredSkills,
                                          LocalDate deadline,
                                          BigDecimal salaryMin,
                                          UUID recruiterId) {
        return new VacancyContent(
                title, "Engineering", 2, EmploymentType.FULL_TIME, WorkplaceType.REMOTE,
                "Colombo", deadline, "Build APIs", "Design scalable services",
                List.of("Develop microservices"), requiredSkills, List.of("Docker"),
                List.of("Git"), 3, "BSc", List.of("AWS"), List.of("English"), "None",
                salaryMin, salaryMin.add(BigDecimal.TEN), "USD", PayPeriod.MONTHLY,
                List.of("HEALTH"), List.of(WeekDay.MON), "9-5", ShiftType.DAY,
                new BigDecimal("40"), recruiterId, UUID.randomUUID(), "TECHNICAL", List.of("Q1"));
    }
}
