package com.talentpipe.matching;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.talentpipe.ai.ContentHash;
import com.talentpipe.ai.EmbeddingAsyncConfig;
import com.talentpipe.ai.EmbeddingBackfillSource;
import com.talentpipe.ai.EmbeddingClient;
import com.talentpipe.ai.EmbeddingKind;
import com.talentpipe.ai.EmbeddingResult;
import com.talentpipe.ai.EmbeddingSyncCoordinator;
import com.talentpipe.ai.EmbeddingVector;
import com.talentpipe.ai.Sha256ContentHasher;
import com.talentpipe.candidate.embedding.CvEmbeddingBackfillSource;
import com.talentpipe.candidate.embedding.CvEmbeddingListener;
import com.talentpipe.candidate.embedding.CvEmbeddingRepository;
import com.talentpipe.candidate.embedding.CvEmbeddingTarget;
import com.talentpipe.candidate.embedding.CvEmbeddingTextFormatter;
import com.talentpipe.candidate.entity.CandidateCv;
import com.talentpipe.candidate.event.CvTextExtractedEvent;
import com.talentpipe.candidate.repository.CandidateCvRepository;
import com.talentpipe.job.VacancyFixtures;
import com.talentpipe.job.embedding.JobEmbeddingBackfillSource;
import com.talentpipe.job.embedding.JobEmbeddingListener;
import com.talentpipe.job.embedding.JobEmbeddingRepository;
import com.talentpipe.job.embedding.JobEmbeddingRepository.VacancyKey;
import com.talentpipe.job.embedding.JobEmbeddingTarget;
import com.talentpipe.job.entity.JobVacancy;
import com.talentpipe.job.event.VacancyPublishedOrUpdatedEvent;
import com.talentpipe.matching.scoring.ApplicationMatchScoreBackfill;
import com.talentpipe.matching.scoring.ApplicationMatchScoreRepository;
import org.springframework.context.ApplicationEventPublisher;
import com.talentpipe.job.repository.JobVacancyRepository;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executor;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

class EmbeddingPlumbingTest {

    private static final UUID TENANT_ID = UUID.randomUUID();
    private static final UUID JOB_ID = UUID.randomUUID();
    private static final UUID CV_ID = UUID.randomUUID();
    private static final String MODEL = "gemini-embedding-001";
    private static final ContentHash HASH = Sha256ContentHasher.hash("Java Spring Boot");
    private static final EmbeddingResult RESULT =
            new EmbeddingResult(EmbeddingVector.of(new float[] {1.0f, 0.0f}, 2), MODEL);

    @Test
    void embeddingAsyncExecutor_configuresBoundedPool() {
        Executor executor = new EmbeddingAsyncConfig().embeddingExecutor();

        assertThat(executor).isInstanceOf(ThreadPoolTaskExecutor.class);
        ThreadPoolTaskExecutor pool = (ThreadPoolTaskExecutor) executor;
        assertThat(pool.getCorePoolSize()).isEqualTo(2);
        assertThat(pool.getMaxPoolSize()).isEqualTo(4);
        assertThat(pool.getThreadNamePrefix()).isEqualTo("embedding-");
        pool.shutdown();
    }

    @Test
    void cvTargetAndListener_handleEligibilityReuseAndDispatch() {
        CandidateCvRepository cvRepo = mock(CandidateCvRepository.class);
        CvEmbeddingRepository embedRepo = mock(CvEmbeddingRepository.class);
        EmbeddingSyncCoordinator coordinator = mock(EmbeddingSyncCoordinator.class);
        CandidateCv extracted = new CandidateCv(
                UUID.randomUUID(), "cv.pdf", "k/1", "application/pdf", 10L, "h", 1);
        extracted.recordExtraction("Java Spring Boot", false, Instant.now());
        when(cvRepo.findById(CV_ID)).thenReturn(Optional.of(extracted));
        when(embedRepo.hasMatchingEmbedding(CV_ID, HASH, MODEL)).thenReturn(true);
        when(embedRepo.copyByContentHash(CV_ID, HASH, MODEL)).thenReturn(true);

        ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
        CvEmbeddingTarget target = new CvEmbeddingTarget(cvRepo, embedRepo, events);
        assertThat(CvEmbeddingTextFormatter.format("  Java   Spring  ")).isEqualTo("Java Spring");
        assertThat(target.loadIfEligible(CV_ID)).get()
                .satisfies(in -> assertThat(in.kind()).isEqualTo(EmbeddingKind.CV));
        assertThat(target.isCurrent(CV_ID, HASH, MODEL)).isTrue();
        assertThat(target.tryReuseByHash(CV_ID, HASH, MODEL)).isTrue();
        target.save(CV_ID, HASH, RESULT);
        verify(embedRepo).upsert(CV_ID, HASH, RESULT);

        new CvEmbeddingListener(coordinator, target).onCvTextExtracted(new CvTextExtractedEvent(CV_ID));
        verify(coordinator).sync(target, CV_ID);
    }

    @Test
    void jobTargetAndListener_rejectDraftAndDisableCrossTenantReuse() {
        JobVacancyRepository vacancyRepo = mock(JobVacancyRepository.class);
        JobEmbeddingRepository embedRepo = mock(JobEmbeddingRepository.class);
        EmbeddingSyncCoordinator coordinator = mock(EmbeddingSyncCoordinator.class);
        VacancyKey key = new VacancyKey(JOB_ID, TENANT_ID);
        JobVacancy draft = VacancyFixtures.draft(TENANT_ID);
        JobVacancy published = VacancyFixtures.published(TENANT_ID);
        when(vacancyRepo.findByIdAndTenantId(JOB_ID, TENANT_ID))
                .thenReturn(Optional.of(draft))
                .thenReturn(Optional.of(published));
        when(embedRepo.hasMatchingEmbedding(key, HASH, MODEL)).thenReturn(false);

        ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
        JobEmbeddingTarget target = new JobEmbeddingTarget(vacancyRepo, embedRepo, events);
        assertThat(target.loadIfEligible(key)).isEmpty();
        assertThat(target.loadIfEligible(key)).get()
                .satisfies(in -> assertThat(in.kind()).isEqualTo(EmbeddingKind.JOB));
        assertThat(target.isCurrent(key, HASH, MODEL)).isFalse();
        assertThat(target.tryReuseByHash(key, HASH, MODEL)).isFalse();
        target.save(key, HASH, RESULT);
        verify(embedRepo).upsert(key, HASH, RESULT);

        new JobEmbeddingListener(coordinator, target)
                .onVacancyPublishedOrUpdated(new VacancyPublishedOrUpdatedEvent(JOB_ID, TENANT_ID));
        verify(coordinator).sync(target, key);
    }

    @Test
    @SuppressWarnings("unchecked")
    void backfillRunnerAndSources_skipWithoutClientAndSyncMissing() {
        ObjectProvider<EmbeddingClient> emptyProvider = mock(ObjectProvider.class);
        EmbeddingBackfillSource source = mock(EmbeddingBackfillSource.class);
        new PendingEmbeddingBackfill(emptyProvider, List.of(source))
                .run(new DefaultApplicationArguments());
        verify(source, never()).backfillMissing(any(), eq(500));

        EmbeddingClient client = mock(EmbeddingClient.class);
        when(client.configuredModelVersion()).thenReturn(MODEL);
        ObjectProvider<EmbeddingClient> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(client);
        when(source.sourceName()).thenReturn("CV");
        when(source.backfillMissing(MODEL, 500)).thenReturn(1);
        new PendingEmbeddingBackfill(provider, List.of(source))
                .run(new DefaultApplicationArguments());
        verify(source).backfillMissing(MODEL, 500);

        ApplicationMatchScoreRepository scoreRepo = mock(ApplicationMatchScoreRepository.class);
        when(scoreRepo.recomputeMissing(200)).thenReturn(200, 17);
        ApplicationMatchScoreBackfill scoreBackfill = new ApplicationMatchScoreBackfill(scoreRepo);
        scoreBackfill.run(new DefaultApplicationArguments());
        verify(scoreRepo, times(2)).recomputeMissing(200);

        CvEmbeddingRepository cvEmbedRepo = mock(CvEmbeddingRepository.class);
        CvEmbeddingTarget cvTarget = mock(CvEmbeddingTarget.class);
        JobEmbeddingRepository jobEmbedRepo = mock(JobEmbeddingRepository.class);
        JobEmbeddingTarget jobTarget = mock(JobEmbeddingTarget.class);
        EmbeddingSyncCoordinator coordinator = mock(EmbeddingSyncCoordinator.class);
        VacancyKey key = new VacancyKey(JOB_ID, TENANT_ID);
        when(cvEmbedRepo.findCvIdsMissingEmbedding(MODEL, 10)).thenReturn(List.of(CV_ID));
        when(jobEmbedRepo.findPublishedJobsMissingEmbedding(MODEL, 10)).thenReturn(List.of(key));
        when(coordinator.sync(cvTarget, CV_ID)).thenReturn(true);
        when(coordinator.sync(jobTarget, key)).thenReturn(true);

        CvEmbeddingBackfillSource cvSource = new CvEmbeddingBackfillSource(cvEmbedRepo, cvTarget, coordinator);
        JobEmbeddingBackfillSource jobSource = new JobEmbeddingBackfillSource(jobEmbedRepo, jobTarget, coordinator);
        assertThat(cvSource.sourceName()).isEqualTo("CV");
        assertThat(cvSource.backfillMissing(MODEL, 10)).isOne();
        assertThat(jobSource.sourceName()).isEqualTo("PUBLISHED_JOB");
        assertThat(jobSource.backfillMissing(MODEL, 10)).isOne();
    }
}
