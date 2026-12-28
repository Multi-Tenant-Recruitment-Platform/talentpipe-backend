package com.talentpipe.common.util;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.talentpipe.common.exception.UnsupportedMediaException;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class DocxArchiveInspectorTest {

    private static byte[] zipOf(Map<String, String> entries) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            for (Map.Entry<String, String> entry : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        return out.toByteArray();
    }

    @Test
    void docxInspector_validArchiveWithEmbeddedChart_passes() throws IOException {
        byte[] docx = zipOf(Map.of(
                "[Content_Types].xml", "<Types/>",
                "word/document.xml", "<w:document/>",
                "word/embeddings/Microsoft_Excel_Worksheet1.xlsx", "chart-bytes"));

        assertThatCode(() -> DocxArchiveInspector.verify(docx)).doesNotThrowAnyException();
    }

    @Test
    void docxInspector_missingRequiredPart_isRejected() throws IOException {
        byte[] incomplete = zipOf(Map.of("word/document.xml", "<w:document/>"));

        assertThatThrownBy(() -> DocxArchiveInspector.verify(incomplete))
                .isInstanceOf(UnsupportedMediaException.class);
    }

    @Test
    void docxInspector_macroPart_isRejected() throws IOException {
        byte[] macro = zipOf(Map.of(
                "[Content_Types].xml", "<Types/>",
                "word/document.xml", "<w:document/>",
                "word/vbaProject.bin", "macro"));

        assertThatThrownBy(() -> DocxArchiveInspector.verify(macro))
                .isInstanceOf(UnsupportedMediaException.class);
    }

    @Test
    void docxInspector_dtdAndUtf16Doctype_areRejectedAndMalformedRelsIgnored() throws IOException {
        byte[] dtd = zipOf(Map.of(
                "[Content_Types].xml", "<!DOCTYPE foo SYSTEM 'http://evil'>",
                "word/document.xml", "<w:document/>"));
        byte[] malformed = zipOf(Map.of(
                "[Content_Types].xml", "<Types/>",
                "word/document.xml", "<w:document/>",
                "word/_rels/document.xml.rels", "<Relationships><broken"));

        ByteArrayOutputStream utf16Out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(utf16Out)) {
            zip.putNextEntry(new ZipEntry("[Content_Types].xml"));
            zip.write("<Types/>".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry("word/document.xml"));
            zip.write("<!DOCTYPE x>".getBytes(StandardCharsets.UTF_16LE));
            zip.closeEntry();
        }

        assertThatThrownBy(() -> DocxArchiveInspector.verify(dtd))
                .isInstanceOf(UnsupportedMediaException.class);
        assertThatThrownBy(() -> DocxArchiveInspector.verify(utf16Out.toByteArray()))
                .isInstanceOf(UnsupportedMediaException.class);
        assertThatCode(() -> DocxArchiveInspector.verify(malformed)).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @CsvSource({
            "http://schemas.openxmlformats.org/officeDocument/2006/relationships/hyperlink, https://linkedin.com/in/kasun-dev",
            "http://schemas.openxmlformats.org/officeDocument/2006/relationships/hyperlink, tel:+94771234567",
            "http://schemas.openxmlformats.org/officeDocument/2006/relationships/hyperlink, linkedin.com/in/nimal",
            "http://schemas.openxmlformats.org/officeDocument/2006/relationships/hyperlink, mailto:nimal perera@example.com",
            "http://schemas.openxmlformats.org/officeDocument/2006/relationships/hyperlink, file:///Users/nimal/portfolio.pdf",
            "http://schemas.openxmlformats.org/officeDocument/2006/relationships/attachedTemplate, file:///C:/Users/nimal/resume.dotx"
    })
    void docxInspector_externalRelationshipsAreIgnoredNotRejected(String relType, String target) throws IOException {
        byte[] docx = zipOf(Map.of(
                "[Content_Types].xml", "<Types/>",
                "word/document.xml", "<w:document/>",
                "word/_rels/document.xml.rels",
                "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                        + "<Relationship Id=\"rId1\" Type=\"" + relType + "\" "
                        + "TargetMode=\"External\" Target=\"" + target + "\"/></Relationships>"));

        assertThatCode(() -> DocxArchiveInspector.verify(docx)).doesNotThrowAnyException();
    }
}
