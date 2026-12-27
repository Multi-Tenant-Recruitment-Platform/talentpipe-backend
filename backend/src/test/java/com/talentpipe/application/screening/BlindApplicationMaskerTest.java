package com.talentpipe.application.screening;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class BlindApplicationMaskerTest {

    private static final String NAME = "Kasun Perera";
    private static final String EMAIL = "kasun.perera@mail.test";

    @Test
    void masksNameContactAndInstitutions_whilePreservingTheDegree() {
        assertThat(BlindApplicationMasker.scrubText(
                "Kasun Perera holds a BSc in Computer Science from University of Moratuwa (kasun.perera@mail.test).",
                NAME, EMAIL))
                .isEqualTo("[REDACTED_NAME] holds a BSc in Computer Science from [REDACTED_INSTITUTION] "
                        + "([REDACTED_CONTACT]).");
        assertThat(BlindApplicationMasker.scrubText("Graduated top 5% at SLIIT.", NAME, EMAIL))
                .isEqualTo("Graduated top 5% at [REDACTED_INSTITUTION].");
        assertThat(BlindApplicationMasker.scrubText(
                "BSc from Peradeniya University, reachable at +94 77 123 4567 or https://linkedin.com/in/kasun.",
                NAME, EMAIL))
                .doesNotContain("Peradeniya").doesNotContain("77 123").doesNotContain("linkedin")
                .contains("[REDACTED_INSTITUTION]").contains("[REDACTED_CONTACT]");
    }

    @Test
    void handlesMissingTextNamesAndLocalPhoneFormats() {
        assertThat(BlindApplicationMasker.scrubText(null, NAME, EMAIL)).isNull();
        assertThat(BlindApplicationMasker.scrubText("   ", NAME, EMAIL)).isEqualTo("   ");
        assertThat(BlindApplicationMasker.scrubText("Call 077 123 4567 or (555) 123-4567.", null, "  "))
                .isEqualTo("Call [REDACTED_CONTACT] or [REDACTED_CONTACT].");
        // Initials are too short to mask on their own without eating the text around them.
        assertThat(BlindApplicationMasker.scrubText("Plan B worked", "A B Sample", null)).isEqualTo("Plan B worked");
    }

    /** Hiding a university must not hide the skills written next to it. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "BSc from University of Moratuwa. Seven years building Java | BSc from [REDACTED_INSTITUTION]. Seven years building Java",
        "Skills: Kafka. Docker. Stanford University graduate         | Skills: Kafka. Docker. [REDACTED_INSTITUTION] graduate",
        "MA from University of St. Andrews in 2019                   | MA from [REDACTED_INSTITUTION] in 2019",
        "St. John's College, Colombo                                 | [REDACTED_INSTITUTION], Colombo"
    })
    void scrubText_stopsAtTheEndOfTheSentence(String text, String expected) {
        assertThat(BlindApplicationMasker.scrubText(text, "Kasun Perera", null)).isEqualTo(expected);
    }
}
