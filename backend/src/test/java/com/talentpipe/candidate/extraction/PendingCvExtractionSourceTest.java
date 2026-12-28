package com.talentpipe.candidate.extraction;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.talentpipe.candidate.embedding.CvEmbeddingBackfillSource;
import com.talentpipe.candidate.entity.CvExtractionStatus;
import com.talentpipe.candidate.repository.CandidateCvRepository;
import com.talentpipe.job.embedding.JobEmbeddingBackfillSource;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.core.annotation.AnnotationAwareOrderComparator;
import org.springframework.data.domain.Limit;

class PendingCvExtractionSourceTest {

    private final CandidateCvRepository cvRepository = mock(CandidateCvRepository.class);
    private final CvExtractionDispatcher dispatcher = mock(CvExtractionDispatcher.class);
    private final PendingCvExtractionSource source = new PendingCvExtractionSource(cvRepository, dispatcher);

    @Test
    void oneCvThatFailsAgain_doesNotStopTheOthers() {
        UUID failing = UUID.randomUUID();
        UUID readable = UUID.randomUUID();
        when(cvRepository.findIdsByExtractionStatus(CvExtractionStatus.PENDING, Limit.of(10)))
                .thenReturn(List.of(failing, readable));
        when(dispatcher.extractNow(failing)).thenReturn(false);
        when(dispatcher.extractNow(readable)).thenReturn(true);

        assertThat(source.backfillMissing("gemini-embedding-001", 10)).isOne();

        verify(dispatcher).extractNow(readable);
        assertThat(source.sourceName()).isEqualTo("PENDING_CV_TEXT");
    }

    @Test
    void cvsAreRead_beforeAnythingIsEmbedded() {
        assertThat(AnnotationAwareOrderComparator.INSTANCE.compare(
                source, new CvEmbeddingBackfillSource(null, null, null))).isNegative();
        assertThat(AnnotationAwareOrderComparator.INSTANCE.compare(
                source, new JobEmbeddingBackfillSource(null, null, null))).isNegative();
    }
}
