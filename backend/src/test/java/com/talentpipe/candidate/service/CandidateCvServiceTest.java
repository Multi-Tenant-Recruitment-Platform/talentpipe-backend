package com.talentpipe.candidate.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.talentpipe.auth.entity.UserStatus;
import com.talentpipe.candidate.entity.Candidate;
import com.talentpipe.candidate.entity.CandidateCv;
import com.talentpipe.candidate.event.CvUploadedEvent;
import com.talentpipe.candidate.repository.CandidateCvRepository;
import com.talentpipe.candidate.validator.CandidateCvValidator;
import com.talentpipe.common.exception.ResourceNotFoundException;
import com.talentpipe.common.storage.FileStorageService;
import java.io.IOException;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;

@ExtendWith(MockitoExtension.class)
class CandidateCvServiceTest {

    @Mock
    private CandidateCvRepository cvRepository;

    @Mock
    private CandidateCvValidator cvValidator;

    @Mock
    private FileStorageService storageService;

    @Mock
    private TalentPoolAuditService auditService;

    @Mock
    private ApplicationEventPublisher events;

    @InjectMocks
    private CandidateCvService cvService;

    private Candidate candidate;

    @BeforeEach
    void setUp() {
        candidate = new Candidate(
                "candidate@example.com",
                "hash",
                "Kasun Perera",
                "200012345678",
                "Colombo",
                "+94 77 123 4567",
                UserStatus.ACTIVE);
    }

    private CandidateCv createCv(String fileName, String key, long size, String hash, int version) {
        return new CandidateCv(
                candidate.getId(),
                fileName,
                key,
                "application/pdf",
                size,
                hash,
                version);
    }

    @Test
    void uploadCvArchivesPreviousAndIncrementsVersion() {
        CandidateCv previousCv = createCv("old.pdf", "candidate/old.pdf", 1000L, "differenthash", 1);

        when(cvRepository.findFirstByCandidateIdAndIsActiveTrue(candidate.getId()))
                .thenReturn(Optional.of(previousCv));

        byte[] newBytes = {0x25, 0x50, 0x44, 0x46, 1, 2, 3};
        MockMultipartFile newFile = new MockMultipartFile(
                "cv",
                "new_resume.pdf",
                "application/pdf",
                newBytes);

        when(storageService.store(eq("candidate"), eq(candidate.getId()), eq("cvs"), eq("new_resume.pdf"), any(), any()))
                .thenReturn("candidate/new_resume.pdf");

        when(cvRepository.save(any(CandidateCv.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        CandidateCv uploaded = cvService.uploadCv(candidate, newFile);

        assertThat(uploaded.getVersion()).isEqualTo(2);
        assertThat(uploaded.isActive()).isTrue();
        assertThat(previousCv.isActive()).isFalse();
        assertThat(previousCv.getArchivedAt()).isNotNull();

        verify(auditService).recordEvent(eq(candidate.getId()), eq("UPDATED_CV"), eq(true), any());
    }

    @Test
    void uploadCvIsIdempotentWhenFileContentIdentical() throws Exception {
        byte[] bytes = {0x25, 0x50, 0x44, 0x46, 1, 2, 3};
        MockMultipartFile file = new MockMultipartFile("cv", "resume.pdf", "application/pdf", bytes);

        java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
        String expectedHash = java.util.HexFormat.of().formatHex(digest.digest(bytes));

        CandidateCv activeCv = createCv("resume.pdf", "key", bytes.length, expectedHash, 1);

        when(cvRepository.findFirstByCandidateIdAndIsActiveTrue(candidate.getId()))
                .thenReturn(Optional.of(activeCv));

        CandidateCv result = cvService.uploadCv(candidate, file);

        assertThat(result).isSameAs(activeCv);
        verify(storageService, never()).store(any(), any(), any(), any(), any(), any());
        verify(auditService, never()).recordEvent(any(), any(), any(Boolean.class), any());
        verify(events, never()).publishEvent(any());
    }

    @Test
    void uploadCvAsksForTheNewCvToBeExtracted() {
        UUID newCvId = UUID.randomUUID();
        CandidateCv saved = mock(CandidateCv.class);
        when(saved.getId()).thenReturn(newCvId);
        when(cvRepository.save(any(CandidateCv.class))).thenReturn(saved);
        byte[] bytes = {0x25, 0x50, 0x44, 0x46, 4, 5, 6};

        cvService.uploadCv(candidate, new MockMultipartFile("cv", "resume.pdf", "application/pdf", bytes));

        verify(events).publishEvent(new CvUploadedEvent(newCvId));
    }

    @Test
    void findActiveCvIdAnswersTheIdOnly() {
        UUID candidateId = UUID.randomUUID();
        UUID cvId = UUID.randomUUID();
        when(cvRepository.findActiveCvId(candidateId)).thenReturn(Optional.of(cvId));

        assertThat(cvService.findActiveCvId(candidateId)).contains(cvId);
        verify(cvRepository, never()).findFirstByCandidateIdAndIsActiveTrue(any());
    }

    @Test
    void removeActiveCvArchivesCvAndAudits() {
        CandidateCv activeCv = createCv("resume.pdf", "key", 100L, "hash", 1);

        when(cvRepository.findFirstByCandidateIdAndIsActiveTrue(candidate.getId()))
                .thenReturn(Optional.of(activeCv));

        cvService.removeActiveCv(candidate);

        assertThat(activeCv.isActive()).isFalse();
        verify(cvRepository).save(activeCv);
        verify(auditService).recordEvent(candidate.getId(), "REMOVED_CV", true, null);
    }

    @Test
    void deactivateForLeavingPoolArchivesCvAndAudits() {
        CandidateCv activeCv = createCv("resume.pdf", "key", 100L, "hash", 1);

        when(cvRepository.findFirstByCandidateIdAndIsActiveTrue(candidate.getId()))
                .thenReturn(Optional.of(activeCv));

        cvService.deactivateForLeavingPool(candidate);

        assertThat(activeCv.isActive()).isFalse();
        verify(cvRepository).save(activeCv);
        verify(auditService).recordEvent(candidate.getId(), "LEFT_POOL", false, null);
    }

    @Test
    void loadActiveCvResourceThrowsWhenNoActiveCv() {
        when(cvRepository.findFirstByCandidateIdAndIsActiveTrue(candidate.getId()))
                .thenReturn(Optional.empty());

        UUID candidateId = candidate.getId();
        assertThatThrownBy(() -> cvService.loadActiveCvResource(candidateId))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("No active CV found");
    }

    @Test
    void uploadCvFirstTimeUploadCreatesVersion1() {
        when(cvRepository.findFirstByCandidateIdAndIsActiveTrue(candidate.getId()))
                .thenReturn(Optional.empty());

        byte[] newBytes = {0x25, 0x50, 0x44, 0x46, 9, 8, 7};
        MockMultipartFile newFile = new MockMultipartFile(
                "cv",
                "first_resume.pdf",
                "application/pdf",
                newBytes);

        when(storageService.store(eq("candidate"), eq(candidate.getId()), eq("cvs"), eq("first_resume.pdf"), any(), any()))
                .thenReturn("candidate/" + candidate.getId() + "/cvs/uuid.pdf");

        when(cvRepository.save(any(CandidateCv.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        CandidateCv uploaded = cvService.uploadCv(candidate, newFile);

        assertThat(uploaded.getVersion()).isEqualTo(1);
        assertThat(uploaded.isActive()).isTrue();
        assertThat(uploaded.getFileName()).isEqualTo("first_resume.pdf");

        verify(auditService).recordEvent(eq(candidate.getId()), eq("UPDATED_CV"), eq(true), any());
    }

    @Test
    void uploadCvThrowsWhenFileBytesFail() throws Exception {
        MultipartFile mockFile = mock(MultipartFile.class);
        when(mockFile.getBytes()).thenThrow(new IOException("Disk read failure"));

        assertThatThrownBy(() -> cvService.uploadCv(candidate, mockFile))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Failed to read CV file bytes");
    }

    @Test
    void removeActiveCvNoOpWhenNoActiveCv() {
        when(cvRepository.findFirstByCandidateIdAndIsActiveTrue(candidate.getId()))
                .thenReturn(Optional.empty());

        cvService.removeActiveCv(candidate);

        verify(cvRepository, never()).save(any());
        verify(auditService, never()).recordEvent(any(), any(), any(Boolean.class), any());
    }

    @Test
    void deactivateForLeavingPoolWhenNoActiveCvAuditsLeftPoolOnly() {
        when(cvRepository.findFirstByCandidateIdAndIsActiveTrue(candidate.getId()))
                .thenReturn(Optional.empty());

        cvService.deactivateForLeavingPool(candidate);

        verify(cvRepository, never()).save(any());
        verify(auditService).recordEvent(candidate.getId(), "LEFT_POOL", false, null);
    }

    @Test
    void loadActiveCvResourceSuccessReturnsPayload() {
        CandidateCv activeCv = createCv("my_cv.pdf", "candidate/key/my_cv.pdf", 500L, "sha256", 1);

        when(cvRepository.findFirstByCandidateIdAndIsActiveTrue(candidate.getId()))
                .thenReturn(Optional.of(activeCv));
        byte[] expectedBytes = {1, 2, 3, 4};
        when(storageService.load("candidate/key/my_cv.pdf")).thenReturn(expectedBytes);

        CandidateCvService.CvDownloadPayload payload = cvService.loadActiveCvResource(candidate.getId());

        assertThat(payload.fileName()).isEqualTo("my_cv.pdf");
        assertThat(payload.mimeType()).isEqualTo("application/pdf");
        assertThat(payload.data()).isEqualTo(expectedBytes);
    }

    @Test
    void uploadCvCleansUpStoredFileWhenRepositorySaveFails() {
        byte[] newBytes = {0x25, 0x50, 0x44, 0x46, 1, 2, 3};
        MockMultipartFile newFile = new MockMultipartFile(
                "cv",
                "resume.pdf",
                "application/pdf",
                newBytes);

        String storedKey = "candidate/" + candidate.getId() + "/cvs/resume.pdf";
        when(storageService.store(eq("candidate"), eq(candidate.getId()), eq("cvs"), eq("resume.pdf"), any(), any()))
                .thenReturn(storedKey);

        when(cvRepository.save(any(CandidateCv.class)))
                .thenThrow(new org.springframework.dao.DataIntegrityViolationException("Unique constraint violation"));

        assertThatThrownBy(() -> cvService.uploadCv(candidate, newFile))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);

        verify(storageService).delete(storedKey);
        verify(events, never()).publishEvent(any());
    }

    @Test
    void cvDownloadPayloadEqualsHashCodeAndToString() {
        byte[] data1 = {1, 2, 3};
        byte[] data2 = {1, 2, 3};
        byte[] diffData = {4, 5};

        CandidateCvService.CvDownloadPayload payload1 =
                new CandidateCvService.CvDownloadPayload("cv.pdf", "application/pdf", data1);
        CandidateCvService.CvDownloadPayload payload2 =
                new CandidateCvService.CvDownloadPayload("cv.pdf", "application/pdf", data2);
        CandidateCvService.CvDownloadPayload diffFile =
                new CandidateCvService.CvDownloadPayload("other.pdf", "application/pdf", data1);
        CandidateCvService.CvDownloadPayload diffMime =
                new CandidateCvService.CvDownloadPayload("cv.pdf", "application/msword", data1);
        CandidateCvService.CvDownloadPayload diffBytes =
                new CandidateCvService.CvDownloadPayload("cv.pdf", "application/pdf", diffData);
        CandidateCvService.CvDownloadPayload nullBytes =
                new CandidateCvService.CvDownloadPayload("cv.pdf", "application/pdf", null);

        assertThat(payload1)
                .isEqualTo(payload1)
                .isEqualTo(payload2)
                .isNotEqualTo(null)
                .isNotEqualTo("string")
                .isNotEqualTo(diffFile)
                .isNotEqualTo(diffMime)
                .isNotEqualTo(diffBytes)
                .hasSameHashCodeAs(payload2);
        assertThat(payload1.toString()).contains("cv.pdf", "application/pdf", "3");
        assertThat(nullBytes.toString()).contains("0");
    }

    @Test
    void anApplicationsCv_isServed_evenIfItHasSinceBeenReplaced() {
        UUID cvId = UUID.randomUUID();
        UUID candidateId = UUID.randomUUID();
        CandidateCv cv = mock(CandidateCv.class);
        when(cv.getCandidateId()).thenReturn(candidateId);
        when(cv.getFileName()).thenReturn("old.pdf");
        when(cv.getMimeType()).thenReturn("application/pdf");
        when(cv.getStorageKey()).thenReturn("cvs/old.pdf");
        when(cvRepository.findById(cvId)).thenReturn(Optional.of(cv));
        when(storageService.load("cvs/old.pdf")).thenReturn(new byte[] {7});

        CandidateCvService.CvDownloadPayload payload = cvService.loadCvResource(cvId, candidateId);

        assertThat(payload.fileName()).isEqualTo("old.pdf");
        assertThat(payload.data()).containsExactly(7);
    }

    @Test
    void anotherCandidatesCv_isNotFound() {
        UUID cvId = UUID.randomUUID();
        UUID someoneElse = UUID.randomUUID();
        CandidateCv cv = mock(CandidateCv.class);
        when(cv.getCandidateId()).thenReturn(UUID.randomUUID());
        when(cvRepository.findById(cvId)).thenReturn(Optional.of(cv));

        assertThatThrownBy(() -> cvService.loadCvResource(cvId, someoneElse))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(storageService, never()).load(any());
    }
}
