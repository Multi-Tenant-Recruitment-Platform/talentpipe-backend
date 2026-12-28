package com.talentpipe.demo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.talentpipe.candidate.entity.CandidateCv;
import com.talentpipe.candidate.entity.CvExtractionStatus;
import com.talentpipe.candidate.repository.CandidateCvRepository;
import com.talentpipe.common.storage.FileStorageService;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class DemoCandidateCvSeederTest {

    @Mock
    CandidateCvRepository cvRepository;

    @Mock
    FileStorageService storageService;

    @InjectMocks
    DemoCandidateCvSeeder seeder;

    @Test
    void seedActiveCv_knownCandidate_savesExtractedPdfAndText() {
        UUID candidateId = UUID.randomUUID();
        when(storageService.store(eq("candidate"), eq(candidateId), eq("cvs"),
                eq("ashan-gunasekara-cv.pdf"), any(byte[].class), eq("application/pdf")))
                .thenReturn("candidate/" + candidateId + "/cvs/ashan.pdf");
        when(cvRepository.save(any(CandidateCv.class))).thenAnswer(inv -> inv.getArgument(0));

        CandidateCv saved = seeder.seedActiveCv(candidateId, "Ashan Gunasekara", "ashan.gunasekara@mail.test");

        ArgumentCaptor<byte[]> bytesCaptor = ArgumentCaptor.forClass(byte[].class);
        verify(storageService).store(eq("candidate"), eq(candidateId), eq("cvs"),
                eq("ashan-gunasekara-cv.pdf"), bytesCaptor.capture(), eq("application/pdf"));
        String pdfContent = new String(bytesCaptor.getValue(), StandardCharsets.US_ASCII);
        assertThat(pdfContent).startsWith("%PDF-1.4").contains("%%EOF");
        assertThat(saved.getExtractionStatus()).isEqualTo(CvExtractionStatus.EXTRACTED);
        assertThat(saved.getExtractedText()).contains("Spring Boot", "Kafka", "PostgreSQL");
        assertThat(saved.isActive()).isTrue();
    }

    @ParameterizedTest
    @CsvSource({
            ", unknown@mail.test, candidate-cv.pdf",
            "Test User, , test-user-cv.pdf",
            "---, fallback@mail.test, candidate-cv.pdf",
            "!a 0;~b-, digits@mail.test, a-0-b-cv.pdf"
    })
    void seedActiveCv_fallbackProfileAndName_handlesDefaultsCleanly(String name, String email, String expectedFile) {
        UUID candidateId = UUID.randomUUID();
        when(storageService.store(eq("candidate"), eq(candidateId), eq("cvs"),
                eq(expectedFile), any(byte[].class), eq("application/pdf")))
                .thenReturn("candidate/" + candidateId + "/cvs/" + expectedFile);
        when(cvRepository.save(any(CandidateCv.class))).thenAnswer(inv -> inv.getArgument(0));

        CandidateCv saved = seeder.seedActiveCv(candidateId, name, email);

        assertThat(saved.getFileName()).isEqualTo(expectedFile);
        assertThat(saved.getExtractionStatus()).isEqualTo(CvExtractionStatus.EXTRACTED);
        assertThat(saved.getExtractedText()).contains("Software Engineering Candidate");
    }

    @Test
    void renderMinimalPdf_handlesBlankLinesAndUnbrokenLongTokens() {
        String longToken = "X".repeat(95);
        byte[] pdf = DemoCandidateCvSeeder.renderMinimalPdf("Header\n\n" + longToken + " tail");
        String rendered = new String(pdf, StandardCharsets.US_ASCII);

        assertThat(rendered)
                .startsWith("%PDF-1.4")
                .contains("(Header) Tj")
                .contains("() Tj")
                .contains("(" + "X".repeat(85) + ") Tj")
                .contains("(XXXXXXXXXX tail) Tj");
    }
}
