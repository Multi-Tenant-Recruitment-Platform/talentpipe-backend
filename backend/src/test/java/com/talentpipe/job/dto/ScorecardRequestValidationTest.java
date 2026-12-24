package com.talentpipe.job.dto;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** What a scorecard must look like before the service sees it. */
class ScorecardRequestValidationTest {

    private static ValidatorFactory factory;
    private static Validator validator;

    @BeforeAll
    static void start() {
        factory = Validation.buildDefaultValidatorFactory();
        validator = factory.getValidator();
    }

    @AfterAll
    static void stop() {
        factory.close();
    }

    @Test
    void oneToTwentyNamedCriteria_withDifferentNames_areValid() {
        assertThat(problems(named("Problem solving"))).isEmpty();
        assertThat(problems(named(names(20)))).isEmpty();
        assertThat(problems(new ScorecardRequest(List.of(
                new ScorecardRequest.Criterion("Teamwork", "Works with others", 10))))).isEmpty();
    }

    @Test
    void noCriteria_orTooMany_areRefused() {
        assertThat(paths(new ScorecardRequest(null))).containsExactly("criteria");
        assertThat(paths(named())).containsExactly("criteria");
        assertThat(paths(named(names(21)))).containsExactly("criteria");
    }

    @Test
    void repeatedNames_areFound_ignoringCaseAndSpaces_onEachRepeat() {
        assertThat(paths(named("Communication", "Teamwork", " COMMUNICATION ", "communication")))
                .containsExactlyInAnyOrder("criteria[2].name", "criteria[3].name");
    }

    @Test
    void aBlankOrMissingName_isOnlyReportedAsMissing_notAsARepeat() {
        List<ScorecardRequest.Criterion> criteria = new ArrayList<>();
        criteria.add(new ScorecardRequest.Criterion(" ", null, null));
        criteria.add(new ScorecardRequest.Criterion(" ", null, null));
        criteria.add(new ScorecardRequest.Criterion(null, null, null));
        criteria.add(null);

        assertThat(problems(new ScorecardRequest(criteria)))
                .extracting(ConstraintViolation::getMessage)
                .doesNotContain("Each criterion needs a different name.");
    }

    @Test
    void longNames_longGuidance_andAnotherScale_areRefused() {
        ScorecardRequest request = new ScorecardRequest(List.of(
                new ScorecardRequest.Criterion("x".repeat(81), null, null),
                new ScorecardRequest.Criterion("Teamwork", "g".repeat(301), null),
                new ScorecardRequest.Criterion("Ownership", null, 5),
                new ScorecardRequest.Criterion("Craft", null, 11)));

        assertThat(paths(request)).containsExactlyInAnyOrder(
                "criteria[0].name", "criteria[1].guidance", "criteria[2].maxScore", "criteria[3].maxScore");
    }

    private static Set<ConstraintViolation<ScorecardRequest>> problems(ScorecardRequest request) {
        return validator.validate(request);
    }

    private static List<String> paths(ScorecardRequest request) {
        return problems(request).stream().map(violation -> violation.getPropertyPath().toString()).toList();
    }

    private static ScorecardRequest named(String... names) {
        return new ScorecardRequest(Arrays.stream(names)
                .map(name -> new ScorecardRequest.Criterion(name, null, null))
                .toList());
    }

    private static String[] names(int count) {
        String[] names = new String[count];
        for (int i = 0; i < count; i++) {
            names[i] = "Criterion " + (i + 1);
        }
        return names;
    }
}
