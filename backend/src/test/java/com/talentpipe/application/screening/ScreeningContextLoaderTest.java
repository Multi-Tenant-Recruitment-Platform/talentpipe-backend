package com.talentpipe.application.screening;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.talentpipe.application.entity.Application;
import com.talentpipe.application.entity.ApplicationStatus;
import com.talentpipe.application.repository.ApplicationRepository;
import com.talentpipe.application.screening.ScreeningContextLoader.ScreeningContext;
import com.talentpipe.candidate.dto.CandidateCvSnapshot;
import com.talentpipe.candidate.entity.CvExtractionStatus;
import com.talentpipe.candidate.extraction.CvExtractionRecorder.CvFile;
import com.talentpipe.candidate.service.CandidateScreeningFacade;
import com.talentpipe.job.dto.ScreeningJobContext;
import com.talentpipe.job.service.JobScreeningFacade;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class ScreeningContextLoaderTest {

    @Mock private ApplicationRepository applicationRepository;
    @Mock private JobScreeningFacade jobScreeningFacade;
    @Mock private CandidateScreeningFacade candidateScreeningFacade;

    private ScreeningContextLoader loader;
    private UUID appId;
    private UUID jobId;
    private UUID candidateId;
    private UUID tenantId;
    private UUID cvId;

    @BeforeEach
    void setUp() {
        loader = new ScreeningContextLoader(applicationRepository, jobScreeningFacade, candidateScreeningFacade);
        appId = UUID.randomUUID();
        jobId = UUID.randomUUID();
        candidateId = UUID.randomUUID();
        tenantId = UUID.randomUUID();
        cvId = UUID.randomUUID();
    }

    @Test
    void loadsFullContextForActiveApplication() {
        Application app = new Application(jobId, candidateId, tenantId, cvId);
        ReflectionTestUtils.setField(app, "id", appId);
        ScreeningJobContext job = new ScreeningJobContext(jobId, "Backend role requirements", List.of(), false);
        CandidateCvSnapshot cv = new CandidateCvSnapshot(
                CvExtractionStatus.EXTRACTED, "Java experience", new CvFile("key", "cv.pdf", "application/pdf"));

        when(applicationRepository.findById(appId)).thenReturn(Optional.of(app));
        when(jobScreeningFacade.loadScreeningContext(jobId, tenantId)).thenReturn(Optional.of(job));
        when(candidateScreeningFacade.findCvForScreening(cvId, candidateId)).thenReturn(Optional.of(cv));

        Optional<ScreeningContext> result = loader.load(appId);

        assertThat(result).contains(new ScreeningContext(appId, tenantId, cvId, job, cv));
        assertThat(loader.isWithdrawn(appId)).isFalse();

        Application appWithoutCv = new Application(jobId, candidateId, tenantId, null);
        ReflectionTestUtils.setField(appWithoutCv, "id", appId);
        when(applicationRepository.findById(appId)).thenReturn(Optional.of(appWithoutCv));
        assertThat(loader.load(appId)).contains(new ScreeningContext(appId, tenantId, null, job, null));
    }

    @Test
    void skipsMissingWithdrawnOrOrphanedApplications() {
        when(applicationRepository.findById(appId)).thenReturn(Optional.empty());
        assertThat(loader.load(appId)).isEmpty();
        assertThat(loader.isWithdrawn(appId)).isTrue();

        Application withdrawn = new Application(jobId, candidateId, tenantId, null);
        withdrawn.changeStatus(ApplicationStatus.WITHDRAWN);
        when(applicationRepository.findById(appId)).thenReturn(Optional.of(withdrawn));
        assertThat(loader.load(appId)).isEmpty();
        assertThat(loader.isWithdrawn(appId)).isTrue();
        verifyNoInteractions(jobScreeningFacade, candidateScreeningFacade);

        Application noVacancy = new Application(jobId, candidateId, tenantId, null);
        when(applicationRepository.findById(appId)).thenReturn(Optional.of(noVacancy));
        when(jobScreeningFacade.loadScreeningContext(jobId, tenantId)).thenReturn(Optional.empty());
        assertThat(loader.load(appId)).isEmpty();
    }
}
