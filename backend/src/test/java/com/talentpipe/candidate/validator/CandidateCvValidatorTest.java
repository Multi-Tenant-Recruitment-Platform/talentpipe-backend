package com.talentpipe.candidate.validator;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.talentpipe.common.exception.InvalidUploadException;
import com.talentpipe.common.exception.UnsupportedMediaException;
import com.talentpipe.common.exception.UploadLimitExceededException;
import com.talentpipe.common.storage.StorageProperties;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;

class CandidateCvValidatorTest {

    private CandidateCvValidator validator;

    @BeforeEach
    void setUp() {
        StorageProperties storageProperties = new StorageProperties(
                "local", "uploads", null, "ap-south-1", null, 0, 0, 0, 5L * 1024 * 1024);
        validator = new CandidateCvValidator(storageProperties);
    }

    @Test
    void acceptsValidCvFormats() throws IOException {
        byte[] pdfBytes = {0x25, 0x50, 0x44, 0x46, 0x2D, 0x31, 0x2E, 0x34}; // "%PDF-1.4"
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            zip.putNextEntry(new ZipEntry("[Content_Types].xml"));
            zip.write("<Types/>".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry("word/document.xml"));
            zip.write("<w:document/>".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        byte[] docxBytes = out.toByteArray();

        assertThatCode(() -> validator.validate(new MockMultipartFile(
                "cv", "resume.pdf", "application/pdf", pdfBytes))).doesNotThrowAnyException();
        assertThatCode(() -> validator.validate(new MockMultipartFile(
                "cv", "resume.docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", docxBytes))).doesNotThrowAnyException();
    }

    @Test
    void rejectsEmptyCv() {
        MockMultipartFile file = new MockMultipartFile(
                "cv",
                "resume.pdf",
                "application/pdf",
                new byte[0]);

        assertThatThrownBy(() -> validator.validate(file))
                .isInstanceOf(InvalidUploadException.class)
                .hasMessageContaining("CV file is empty");
    }

    @Test
    void rejectsOversizedCv() {
        byte[] pdfHeader = {0x25, 0x50, 0x44, 0x46};
        byte[] bigData = new byte[(6 * 1024 * 1024)];
        System.arraycopy(pdfHeader, 0, bigData, 0, pdfHeader.length);

        MockMultipartFile file = new MockMultipartFile(
                "cv",
                "resume.pdf",
                "application/pdf",
                bigData);

        assertThatThrownBy(() -> validator.validate(file))
                .isInstanceOf(UploadLimitExceededException.class)
                .hasMessageContaining("exceeds the maximum limit");
    }

    @ParameterizedTest
    @CsvSource({
            "fake.pdf, application/pdf, PDF",
            "fake.docx, application/vnd.openxmlformats-officedocument.wordprocessingml.document, DOCX"
    })
    void rejectsCvWithInvalidMagicBytes(String filename, String mimeType, String expectedFormat) {
        MockMultipartFile file = new MockMultipartFile(
                "cv",
                filename,
                mimeType,
                new byte[]{0x00, 0x01, 0x02, 0x03, 0x04});

        assertThatThrownBy(() -> validator.validate(file))
                .isInstanceOf(UnsupportedMediaException.class)
                .hasMessageContaining("does not match a valid " + expectedFormat + " format");
    }

    @Test
    void rejectsCvWhenHeaderReadThrowsIOException() {
        MultipartFile faultyFile = new MockMultipartFile("cv", "resume.pdf", "application/pdf", new byte[]{1, 2, 3, 4}) {
            @Override
            public java.io.InputStream getInputStream() throws IOException {
                throw new IOException("Stream error");
            }

            @Override
            public byte[] getBytes() throws IOException {
                throw new IOException("Stream error");
            }
        };

        assertThatThrownBy(() -> validator.validate(faultyFile))
                .isInstanceOf(InvalidUploadException.class)
                .hasMessageContaining("Could not read CV file content");
    }

    @Test
    void rejectsCvWhenHeaderIsTooShort() {
        byte[] shortBytes = {0x25}; // shorter than 4-byte prefix
        MockMultipartFile file = new MockMultipartFile(
                "cv",
                "short.pdf",
                "application/pdf",
                shortBytes);

        assertThatThrownBy(() -> validator.validate(file))
                .isInstanceOf(UnsupportedMediaException.class)
                .hasMessageContaining("does not match a valid PDF format");
    }
}
