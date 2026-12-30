package com.talentpipe.candidate.dto;

import static org.assertj.core.api.Assertions.assertThat;

import com.talentpipe.candidate.entity.CvExtractionStatus;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullSource;

class CvWarningResponseTest {

    @ParameterizedTest
    @EnumSource(value = CvExtractionStatus.class, names = {"EMPTY_OR_SCANNED", "FAILED"})
    void unsupportedStatuses_produceUnsupportedCvWarning(CvExtractionStatus status) {
        CvWarningResponse candidateWarning = CvWarningResponse.forCandidate(status);
        CvWarningResponse recruiterWarning = CvWarningResponse.forRecruiter(status);

        assertThat(CvWarningResponse.isUnsupported(status)).isTrue();
        assertThat(candidateWarning.code()).isEqualTo("UNSUPPORTED_CV");
        assertThat(candidateWarning.label()).isEqualTo("Unsupported CV");
        assertThat(candidateWarning.message()).contains("text-based PDF or Word");
        assertThat(recruiterWarning.code()).isEqualTo("UNSUPPORTED_CV");
        assertThat(recruiterWarning.label()).isEqualTo("Unsupported CV");
        assertThat(recruiterWarning.message()).contains("manual review");
    }

    @ParameterizedTest
    @NullSource
    @EnumSource(value = CvExtractionStatus.class, names = {"PENDING", "EXTRACTED"})
    void readableOrPendingStatuses_returnNoWarning(CvExtractionStatus status) {
        assertThat(CvWarningResponse.isUnsupported(status)).isFalse();
        assertThat(CvWarningResponse.forCandidate(status)).isNull();
        assertThat(CvWarningResponse.forRecruiter(status)).isNull();
    }
}
