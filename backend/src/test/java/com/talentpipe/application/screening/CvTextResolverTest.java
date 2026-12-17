package com.talentpipe.application.screening;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.talentpipe.ai.CvTextExtractor;
import com.talentpipe.ai.ExtractedCvResult;
import com.talentpipe.ai.UnreadableCvException;
import com.talentpipe.application.screening.CvTextResolver.CvResolutionResult;
import com.talentpipe.application.screening.ScreeningContextLoader.ScreeningContext;
import com.talentpipe.candidate.dto.CandidateCvSnapshot;
import com.talentpipe.candidate.entity.CvExtractionStatus;
import com.talentpipe.candidate.extraction.CvExtractionRecorder.CvFile;
import com.talentpipe.candidate.service.CandidateScreeningFacade;
import com.talentpipe.job.dto.ScreeningJobContext;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.client.ResourceAccessException;

@ExtendWith(MockitoExtension.class)
class CvTextResolverTest {

    private static final String VALID_TEXT = "Experienced Java and Spring Boot engineer with 6 years building REST APIs.";

    @Mock private CandidateScreeningFacade candidateFacade;
    @Mock private CvTextExtractor cvTextExtractor;

    private CvTextResolver resolver;
    private UUID cvId;
    private ScreeningJobContext job;
    private CvFile file;

    @BeforeEach
    void setUp() {
        resolver = new CvTextResolver(candidateFacade, cvTextExtractor);
        cvId = UUID.randomUUID();
        job = new ScreeningJobContext(UUID.randomUUID(), "Backend engineering role description.", List.of(), false);
        file = new CvFile("key/cv.pdf", "cv.pdf", "application/pdf");
    }

    @Test
    void returnsMissingReasonWhenNoCvAttached() {
        ScreeningContext context = new ScreeningContext(UUID.randomUUID(), UUID.randomUUID(), null, job, null);

        assertThat(resolver.resolveText(context))
                .isEqualTo(new CvResolutionResult.Unavailable("No CV attached to this application."));

        ScreeningContext missingSnapshot = new ScreeningContext(UUID.randomUUID(), UUID.randomUUID(), cvId, job, null);
        assertThat(resolver.resolveText(missingSnapshot))
                .isEqualTo(new CvResolutionResult.Unavailable("No CV attached to this application."));
        verifyNoInteractions(cvTextExtractor);
    }

    @Test
    void rejectsScannedFailedAndTooShortExtractedCvs() {
        assertUnavailable(new CandidateCvSnapshot(CvExtractionStatus.EMPTY_OR_SCANNED, null, file), "scanned");
        assertUnavailable(new CandidateCvSnapshot(CvExtractionStatus.FAILED, null, file), "failed");
        assertUnavailable(new CandidateCvSnapshot(CvExtractionStatus.EXTRACTED, null, file), "not ready");
        assertUnavailable(new CandidateCvSnapshot(CvExtractionStatus.EXTRACTED, "Too short", file), "too short");
    }

    @Test
    void truncatesOverlongExtractedCvAtSurrogateSafeLimit() {
        String longCv = "X".repeat(49_999) + "\uD83D\uDE80trailing";
        ScreeningContext context = context(new CandidateCvSnapshot(CvExtractionStatus.EXTRACTED, longCv, file));

        CvResolutionResult result = resolver.resolveText(context);

        assertThat(result).isInstanceOf(CvResolutionResult.Ready.class);
        String text = ((CvResolutionResult.Ready) result).text();
        assertThat(text).hasSize(49_999);
        assertThat(Character.isHighSurrogate(text.charAt(text.length() - 1))).isFalse();

        String plainOverlong = "A".repeat(50_010);
        CvResolutionResult plainResult = resolver.resolveText(
                context(new CandidateCvSnapshot(CvExtractionStatus.EXTRACTED, plainOverlong, file)));
        assertThat(((CvResolutionResult.Ready) plainResult).text()).hasSize(50_000);
    }

    @Test
    void backfillsPendingCvWhenFileNeedsExtraction() {
        ScreeningContext context = context(new CandidateCvSnapshot(CvExtractionStatus.PENDING, null, file));
        ExtractedCvResult extracted = new ExtractedCvResult(VALID_TEXT, VALID_TEXT.length(), 1, false);
        when(candidateFacade.prepareBackfillExtraction(cvId)).thenReturn(Optional.of(file));
        when(candidateFacade.loadCvBytes("key/cv.pdf")).thenReturn(new byte[] {1, 2, 3});
        when(cvTextExtractor.extract(new byte[] {1, 2, 3}, "cv.pdf", "application/pdf")).thenReturn(extracted);
        when(candidateFacade.refreshCvSnapshot(cvId))
                .thenReturn(Optional.of(new CandidateCvSnapshot(CvExtractionStatus.EXTRACTED, VALID_TEXT, file)));

        CvResolutionResult result = resolver.resolveText(context);

        verify(candidateFacade).recordBackfilledExtraction(cvId, extracted);
        assertThat(result).isEqualTo(new CvResolutionResult.Ready(VALID_TEXT));
    }

    @Test
    void handlesConcurrentExtractionOrHashDeduplicationWithoutHttpCall() {
        ScreeningContext context = context(new CandidateCvSnapshot(CvExtractionStatus.PENDING, null, file));
        when(candidateFacade.prepareBackfillExtraction(cvId)).thenReturn(Optional.empty());
        when(candidateFacade.refreshCvSnapshot(cvId))
                .thenReturn(Optional.of(new CandidateCvSnapshot(CvExtractionStatus.EXTRACTED, VALID_TEXT, file)));

        CvResolutionResult result = resolver.resolveText(context);

        verifyNoInteractions(cvTextExtractor);
        assertThat(result).isEqualTo(new CvResolutionResult.Ready(VALID_TEXT));
    }

    @Test
    void marksUnreadableCvDuringBackfill() {
        ScreeningContext context = context(new CandidateCvSnapshot(CvExtractionStatus.PENDING, null, file));
        when(candidateFacade.prepareBackfillExtraction(cvId)).thenReturn(Optional.of(file));
        when(candidateFacade.loadCvBytes("key/cv.pdf")).thenReturn(new byte[] {9});
        when(cvTextExtractor.extract(new byte[] {9}, "cv.pdf", "application/pdf"))
                .thenThrow(new UnreadableCvException("corrupt"));

        assertThat(resolver.resolveText(context))
                .isEqualTo(new CvResolutionResult.Unavailable("CV file could not be read for screening."));
        verify(candidateFacade).recordBackfilledFailure(cvId);
    }

    @Test
    void marksNullOrPendingCvDuringBackfill() {
        ScreeningContext context = context(new CandidateCvSnapshot(CvExtractionStatus.PENDING, null, file));
        when(candidateFacade.prepareBackfillExtraction(cvId)).thenReturn(Optional.of(file));
        when(candidateFacade.loadCvBytes("key/cv.pdf")).thenReturn(new byte[] {9});
        when(cvTextExtractor.extract(new byte[] {9}, "cv.pdf", "application/pdf")).thenReturn(null);

        assertThat(resolver.resolveText(context))
                .isEqualTo(new CvResolutionResult.Unavailable("CV extraction returned no content."));

        when(candidateFacade.prepareBackfillExtraction(cvId)).thenReturn(Optional.empty());
        when(candidateFacade.refreshCvSnapshot(cvId))
                .thenReturn(Optional.of(new CandidateCvSnapshot(CvExtractionStatus.PENDING, null, file)));
        assertThat(resolver.resolveText(context))
                .isEqualTo(new CvResolutionResult.Unavailable("CV text is not ready for screening."));
    }

    @Test
    void handlesServiceTimeoutDuringBackfill() {
        ScreeningContext context = context(new CandidateCvSnapshot(CvExtractionStatus.PENDING, null, file));
        when(candidateFacade.prepareBackfillExtraction(cvId)).thenReturn(Optional.of(file));
        when(candidateFacade.loadCvBytes("key/cv.pdf")).thenReturn(new byte[] {9});
        when(cvTextExtractor.extract(new byte[] {9}, "cv.pdf", "application/pdf"))
                .thenThrow(new ResourceAccessException("down"));

        assertThat(resolver.resolveText(context))
                .isEqualTo(new CvResolutionResult.Unavailable("CV extraction service unavailable."));
    }

    private void assertUnavailable(CandidateCvSnapshot snapshot, String expectedFragment) {
        CvResolutionResult result = resolver.resolveText(context(snapshot));
        assertThat(result).isInstanceOf(CvResolutionResult.Unavailable.class);
        assertThat(((CvResolutionResult.Unavailable) result).reason()).containsIgnoringCase(expectedFragment);
    }

    private ScreeningContext context(CandidateCvSnapshot snapshot) {
        return new ScreeningContext(UUID.randomUUID(), UUID.randomUUID(), cvId, job, snapshot);
    }
}
