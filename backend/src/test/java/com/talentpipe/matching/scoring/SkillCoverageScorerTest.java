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
        "Node.js, Built APIs with Node and Express, true",
        "Node.js, Managed Kubernetes node pools and autoscaling, false",
        "Node.js, Deployed worker node instances on AWS, false",
        "Node.js, Traversed linked list node and DOM node, false",
        "Spring Boot, Microservices in SpringBoot and Docker, true",
        "Java, Strong Java8 and Python3 skills, true",
        "Python, Strong Java8 and Python3 skills, true",
        "Go, Ready to go the extra mile for users, false",
        "Go, Go-getter with strong product ownership, false",
        "Go, Go live support for production releases, false",
        "Go, Backend microservices in Go and Docker, true",
        "Go, Built services using Golang, true",
        "R, Worked in the R&D engineering team, false",
        "R, Reviewed with K. R. Fernando on analytics, false",
        "R, Statistical modeling with R and Python, true",
        "R, Data visualization using R., true",
        "C, Experienced in C and C++, true",
        "C, Proficient in C., true",
        "C, Contact John C. Silva for references, false",
        "C, C-level stakeholder management and C.V. review, false",
        "C, Grade C certificate and USB-C hardware, false",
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
        ".NET, Enterprise APIs with C# and .NET 8, true",
        ".NET, Built ASP.NET Core web APIs, true"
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
    void evaluate_deduplicatesAliasGroupsAsOneSkill() {
        JobSkillProfile profile = new JobSkillProfile(
                List.of("Postgres", "PostgreSQL", "Docker"),
                List.of("psql"),
                List.of("k8s", "Kubernetes"));

        SkillCoverageResult result = scorer.evaluate("Used Postgres, Docker, and Kubernetes.", profile);

        assertThat(result.coreCoverage()).isEqualTo(1.0);
        assertThat(result.preferredCoverage()).isEqualTo(1.0);
        assertThat(result.matchedSkills()).containsExactly("Postgres", "Docker", "k8s");
        assertThat(result.missingSkills()).isEmpty();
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
