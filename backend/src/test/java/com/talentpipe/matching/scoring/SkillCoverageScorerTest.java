package com.talentpipe.matching.scoring;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class SkillCoverageScorerTest {

    private final SkillCoverageScorer scorer = new SkillCoverageScorer();

    @ParameterizedTest
    @CsvSource({
        "PostgreSQL, Built APIs with Postgres and Redis, true",
        "Kubernetes, Deployed services to K8s clusters, true",
        "Next.js, Built frontend using NextJS and Tailwind, true",
        "Node.js, Backend services in NodeJS, true",
        "CI/CD, Automated pipelines with CICD workflows, true",
        "AWS, Hosted on Amazon Web Services EC2, true",
        "GCP, Deployed on Google Cloud Platform, true",
        "REST API, Built RESTful microservices with Spring, true",
        "REST API, Take a rest after the sprint ends, false",
        "TypeScript, Strong TS and React background, false",
        "JavaScript, Reviewed JS notes in docs, false",
        "Terraform, Used TF code for other meanings, false",
        "Java, Expert in JavaScript and TypeScript, false",
        "Go, Experience with MongoDB and Mongoose, false",
        "Git, Managed repositories on GitHub, false",
        "C++, Built high-frequency engine in C++20? C++ experience, true",
        "C#, Enterprise APIs with C# and .NET 8, true",
        ".NET, Enterprise APIs with C# and .NET 8, true"
    })
    void evaluate_handlesAliasesBoundariesAndSymbols(String requiredSkill, String cvText, boolean expectedMatch) {
        JobSkillProfile profile = new JobSkillProfile(List.of(requiredSkill), List.of(), List.of());

        SkillCoverageResult result = scorer.evaluate(cvText, profile);

        if (expectedMatch) {
            assertThat(result.coreCoverage()).isEqualTo(1.0);
            assertThat(result.matchedSkills()).containsExactly(requiredSkill);
            assertThat(result.missingSkills()).isEmpty();
        } else {
            assertThat(result.coreCoverage()).isEqualTo(0.0);
            assertThat(result.matchedSkills()).isEmpty();
            assertThat(result.missingSkills()).containsExactly(requiredSkill);
        }
    }

    @Test
    void evaluate_deduplicatesCoreAndPreferredAndPreservesJobLabels() {
        JobSkillProfile profile = new JobSkillProfile(
                List.of("Java", "Docker", "java"),
                List.of("Docker", "AWS"),
                List.of("aws", "Kubernetes", "Terraform"));

        SkillCoverageResult result = scorer.evaluate("Backend dev: Java, AWS, and K8s.", profile);

        assertThat(result.coreCoverage()).isEqualTo(2.0 / 3.0);
        assertThat(result.preferredCoverage()).isEqualTo(0.5);
        assertThat(result.matchedSkills()).containsExactly("Java", "AWS", "Kubernetes");
        assertThat(result.missingSkills()).containsExactly("Docker", "Terraform");
    }

    @Test
    void evaluate_returnsNullCoveragesWhenCvTextOrBucketsMissing() {
        JobSkillProfile populated = new JobSkillProfile(List.of("Java"), List.of(), List.of("Docker"));

        SkillCoverageResult noCv = scorer.evaluate("   ", populated);
        assertThat(noCv.coreCoverage()).isNull();
        assertThat(noCv.preferredCoverage()).isNull();
        assertThat(noCv.matchedSkills()).isEmpty();
        assertThat(noCv.missingSkills()).isEmpty();

        SkillCoverageResult emptyJob = scorer.evaluate("Java Docker", JobSkillProfile.empty());
        assertThat(emptyJob.coreCoverage()).isNull();
        assertThat(emptyJob.preferredCoverage()).isNull();
        assertThat(emptyJob.matchedSkills()).isEmpty();
        assertThat(emptyJob.missingSkills()).isEmpty();
    }

    @Test
    void evaluate_supportsCustomAliasCatalog() {
        SkillAliasCatalog custom = SkillAliasCatalog.of(Map.of("spring boot", List.of("springboot")));
        SkillCoverageScorer customScorer = SkillCoverageScorer.withCatalog(custom);
        JobSkillProfile profile = new JobSkillProfile(List.of("Spring Boot"), List.of(), List.of());

        SkillCoverageResult result = customScorer.evaluate("Built APIs in SpringBoot", profile);

        assertThat(result.coreCoverage()).isEqualTo(1.0);
        assertThat(result.matchedSkills()).containsExactly("Spring Boot");
    }

    @Test
    void normalizer_handlesNullAndPunctuation() {
        assertThat(SkillTextNormalizer.normalize(null)).isEmpty();
        assertThat(SkillTextNormalizer.normalize("C++, C# / .NET — Node.js!")).isEqualTo("c++ c# .net node.js");
    }
}
