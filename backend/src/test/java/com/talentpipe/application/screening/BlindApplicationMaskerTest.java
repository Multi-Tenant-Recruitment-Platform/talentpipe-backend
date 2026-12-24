package com.talentpipe.application.screening;

import static org.assertj.core.api.Assertions.assertThat;

import com.talentpipe.application.dto.RecommendationBand;
import com.talentpipe.application.dto.ScoredApplicationResponse;
import com.talentpipe.application.dto.ScoredApplicationResponse.ApplicantView;
import com.talentpipe.application.dto.ScoredApplicationResponse.ScreeningDetail;
import com.talentpipe.application.entity.ApplicationStatus;
import com.talentpipe.application.entity.CriterionScore;
import com.talentpipe.application.entity.ScreeningStatus;
import com.talentpipe.pipeline.entity.StageType;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class BlindApplicationMaskerTest {

    private static final UUID APP_ID = UUID.fromString("a3f19c02-1234-4abc-9def-0123456789ab");
    private static final UUID JOB_ID = UUID.randomUUID();
    private static final UUID CANDIDATE_ID = UUID.randomUUID();

    @Test
    void leavesIdentityUntouchedWhenBlindModeOffOrTheApplicantReachedOnboard() {
        ScoredApplicationResponse raw = sample(ApplicationStatus.APPLIED);

        assertThat(BlindApplicationMasker.present(raw, false, StageType.INTERVIEW)).isSameAs(raw);

        ScoredApplicationResponse onboard = sample(ApplicationStatus.APPLIED);
        assertThat(BlindApplicationMasker.present(onboard, true, StageType.ONBOARD)).isSameAs(onboard);
    }

    @Test
    void masksAShortlistedApplicantAtInterview_untilOnboard() {
        ScoredApplicationResponse shortlisted = sample(ApplicationStatus.SHORTLISTED);

        ScoredApplicationResponse masked = BlindApplicationMasker.present(shortlisted, true, StageType.INTERVIEW);

        assertThat(masked.applicant().name()).startsWith("Anonymous Applicant #");
        assertThat(masked.applicant().email()).isNull();
        assertThat(masked.screening().summary()).doesNotContain("Kasun Perera");
    }

    @Test
    void masksNameEmailContactAndInstitutionsUntilOnboard_whilePreservingDegree() {
        ScoredApplicationResponse masked = BlindApplicationMasker.present(
                sample(ApplicationStatus.APPLIED), true, StageType.SCREENING);

        assertThat(masked.applicant().name()).isEqualTo("Anonymous Applicant #A3F19C02");
        assertThat(masked.applicant().email()).isNull();

        assertThat(masked.screening().summary())
                .doesNotContain("Kasun Perera")
                .doesNotContain("University of Moratuwa")
                .doesNotContain("kasun.perera@mail.test")
                .contains("BSc in Computer Science")
                .contains("[REDACTED_NAME]")
                .contains("[REDACTED_INSTITUTION]")
                .contains("[REDACTED_CONTACT]");

        assertThat(masked.screening().strengths().get(0))
                .doesNotContain("SLIIT")
                .contains("[REDACTED_INSTITUTION]");

        assertThat(masked.screening().criterionScores().get(0).rationale())
                .doesNotContain("Peradeniya University")
                .doesNotContain("+94 77 123 4567")
                .doesNotContain("linkedin.com/in/kasun")
                .contains("[REDACTED_INSTITUTION]")
                .contains("[REDACTED_CONTACT]");
    }

    @Test
    void handlesUnscreenedApplicationsSafelyUnderBlindMode() {
        ScoredApplicationResponse unscreened = new ScoredApplicationResponse(
                APP_ID, JOB_ID, ApplicationStatus.IN_REVIEW, Instant.now(),
                new ApplicantView(CANDIDATE_ID, "Nimali Silva", "nimali@mail.test"),
                ScreeningDetail.unscreened());

        ScoredApplicationResponse masked = BlindApplicationMasker.present(unscreened, true, StageType.SCREENING);

        assertThat(masked.applicant().name()).isEqualTo("Anonymous Applicant #A3F19C02");
        assertThat(masked.applicant().email()).isNull();
        assertThat(masked.screening().status()).isNull();
    }

    @Test
    void handlesNullListsBlankTextShortNameTokensAndLocalPhoneFormatsSafely() {
        ScoredApplicationResponse sparse = new ScoredApplicationResponse(
                APP_ID,
                JOB_ID,
                ApplicationStatus.APPLIED,
                Instant.parse("2026-11-27T08:00:00Z"),
                new ApplicantView(CANDIDATE_ID, "A B Sample", null),
                new ScreeningDetail(
                        ScreeningStatus.SCORED,
                        75,
                        RecommendationBand.MANUAL_REVIEW,
                        "   ",
                        null,
                        List.of(),
                        null,
                        "gemini-3.5-flash",
                        "v1",
                        false,
                        null,
                        Instant.now()));

        ScoredApplicationResponse masked = BlindApplicationMasker.present(sparse, true, StageType.INTERVIEW);
        assertThat(masked.screening().summary()).isEqualTo("   ");
        assertThat(masked.screening().strengths()).isEmpty();
        assertThat(masked.screening().criterionScores()).isEmpty();

        ScoredApplicationResponse nullScreeningAndName = new ScoredApplicationResponse(
                APP_ID, JOB_ID, ApplicationStatus.IN_REVIEW, Instant.now(),
                new ApplicantView(CANDIDATE_ID, null, "  "),
                new ScreeningDetail(
                        ScreeningStatus.SCORED, 70, RecommendationBand.MANUAL_REVIEW,
                        "Call 077 123 4567 or (555) 123-4567.",
                        List.of(), List.of(), List.of(), "gemini-3.5-flash", "v1", false, null, Instant.now()));
        ScoredApplicationResponse maskedNullName = BlindApplicationMasker.present(
                nullScreeningAndName, true, StageType.INTERVIEW);
        assertThat(maskedNullName.screening().summary()).isEqualTo("Call [REDACTED_CONTACT] or [REDACTED_CONTACT].");

        ScoredApplicationResponse noDetail = new ScoredApplicationResponse(
                APP_ID, JOB_ID, ApplicationStatus.APPLIED, Instant.now(),
                new ApplicantView(CANDIDATE_ID, "Sam Silva", "sam@mail.test"), null);
        assertThat(BlindApplicationMasker.present(noDetail, true, StageType.INTERVIEW).screening()).isNull();
    }

    private static ScoredApplicationResponse sample(ApplicationStatus status) {
        return new ScoredApplicationResponse(
                APP_ID,
                JOB_ID,
                status,
                Instant.parse("2026-11-27T08:00:00Z"),
                new ApplicantView(CANDIDATE_ID, "Kasun Perera", "kasun.perera@mail.test"),
                new ScreeningDetail(
                        ScreeningStatus.SCORED,
                        88,
                        RecommendationBand.AUTO_SHORTLIST,
                        "Kasun Perera holds a BSc in Computer Science from University of Moratuwa (kasun.perera@mail.test).",
                        List.of("Graduated top 5% at SLIIT."),
                        List.of("No Kubernetes mention."),
                        List.of(new CriterionScore(
                                "Education",
                                92,
                                "BSc from Peradeniya University, reachable at +94 77 123 4567 or https://linkedin.com/in/kasun.")),
                        "gemini-2.5-flash",
                        "v1",
                        false,
                        null,
                        Instant.parse("2026-11-27T08:01:00Z")));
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
