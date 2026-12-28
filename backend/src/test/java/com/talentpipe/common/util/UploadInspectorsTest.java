package com.talentpipe.common.util;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.talentpipe.common.exception.UnsupportedMediaException;
import com.talentpipe.common.storage.CanonicalMediaType;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class UploadInspectorsTest {

    private final RasterImageInspector rasterInspector = new RasterImageInspector();

    private static byte[] tinyImage(String format) throws IOException {
        BufferedImage image = new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, format, out);
        return out.toByteArray();
    }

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
    void rasterInspector_validPngAndJpeg_areAcceptedAndReencoded() throws IOException {
        byte[] png = tinyImage("png");
        byte[] jpg = tinyImage("jpg");

        assertThat(rasterInspector.inspect(png, "logo.png")).isEqualTo(CanonicalMediaType.PNG);
        assertThat(rasterInspector.inspect(jpg, "logo.jpg")).isEqualTo(CanonicalMediaType.JPEG);
        assertThat(rasterInspector.stripMetadata(png, CanonicalMediaType.PNG)).isNotEmpty();
    }

    @Test
    void rasterInspector_svgPayload_isRejected() {
        byte[] svg = "<svg xmlns=\"http://www.w3.org/2000/svg\"/>".getBytes(StandardCharsets.UTF_8);

        assertThatThrownBy(() -> rasterInspector.inspect(svg, "logo.svg"))
                .isInstanceOf(UnsupportedMediaException.class);
    }

    @Test
    void rasterInspector_validWebpHeader_isAccepted() {
        byte[] webp = {'R', 'I', 'F', 'F', 0, 0, 0, 0, 'W', 'E', 'B', 'P', 0, 0};

        assertThat(rasterInspector.inspect(webp, "cover.webp")).isEqualTo(CanonicalMediaType.WEBP);
    }

    @Test
    void pdfInspector_cleanPdf_passes() {
        byte[] clean = "%PDF-1.7\n1 0 obj << /Type /Catalog >> endobj\n".getBytes(StandardCharsets.ISO_8859_1);

        assertThatCode(() -> PdfDocumentInspector.verify(clean)).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/JavaScript", "/JS", "/OpenAction", "/AA", "/Launch", "/EmbeddedFile"})
    void pdfInspector_activeContentMarker_isRejected(String marker) {
        byte[] payload = ("%PDF-1.7\n<< " + marker + " (x) >>\n").getBytes(StandardCharsets.ISO_8859_1);

        assertThatThrownBy(() -> PdfDocumentInspector.verify(payload))
                .isInstanceOf(UnsupportedMediaException.class);
    }

    @Test
    void pdfInspector_wrongHeader_isRejected() {
        byte[] fake = "not a pdf".getBytes(StandardCharsets.UTF_8);

        assertThatThrownBy(() -> PdfDocumentInspector.verify(fake))
                .isInstanceOf(UnsupportedMediaException.class);
    }

    @Test
    void docxInspector_validArchive_passes() throws IOException {
        byte[] docx = zipOf(Map.of(
                "[Content_Types].xml", "<Types/>",
                "word/document.xml", "<w:document/>"));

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
    void docxInspector_dtdAndUnsafeExternalRelationships_areRejected() throws IOException {
        byte[] dtd = zipOf(Map.of(
                "[Content_Types].xml", "<!DOCTYPE foo SYSTEM 'http://evil'>",
                "word/document.xml", "<w:document/>"));
        byte[] externalTemplate = zipOf(Map.of(
                "[Content_Types].xml", "<Types/>",
                "word/document.xml", "<w:document/>",
                "word/_rels/document.xml.rels",
                "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                        + "<Relationship Id=\"rId1\" "
                        + "Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/attachedTemplate\" "
                        + "TargetMode=\"External\" Target=\"http://evil/t.dotm\"/></Relationships>"));
        byte[] unsafeScheme = zipOf(Map.of(
                "[Content_Types].xml", "<Types/>",
                "word/document.xml", "<w:document/>",
                "word/_rels/document.xml.rels",
                "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                        + "<Relationship Id=\"rId1\" "
                        + "Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/hyperlink\" "
                        + "TargetMode=\"External\" Target=\"javascript:alert(1)\"/></Relationships>"));

        assertThatThrownBy(() -> DocxArchiveInspector.verify(dtd))
                .isInstanceOf(UnsupportedMediaException.class);
        assertThatThrownBy(() -> DocxArchiveInspector.verify(externalTemplate))
                .isInstanceOf(UnsupportedMediaException.class);
        assertThatThrownBy(() -> DocxArchiveInspector.verify(unsafeScheme))
                .isInstanceOf(UnsupportedMediaException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "https://linkedin.com/in/kasun-dev",
            "http://example.com/portfolio",
            "mailto:kasun@example.com"
    })
    void docxInspector_safeExternalHyperlink_isAccepted(String target) throws IOException {
        byte[] docx = zipOf(Map.of(
                "[Content_Types].xml", "<Types/>",
                "word/document.xml", "<w:document/>",
                "word/_rels/document.xml.rels",
                "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                        + "<Relationship Id=\"rId1\" "
                        + "Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/hyperlink\" "
                        + "TargetMode=\"External\" Target=\"" + target + "\"/></Relationships>"));

        assertThatCode(() -> DocxArchiveInspector.verify(docx)).doesNotThrowAnyException();
    }
}
