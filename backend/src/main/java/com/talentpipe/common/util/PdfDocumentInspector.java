package com.talentpipe.common.util;

import com.talentpipe.common.exception.UnsupportedMediaException;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Inspects uploaded PDF bytes for valid {@code %PDF-} signature and blocks
 * common active-content markers (/JavaScript, /OpenAction, /Launch, /EmbeddedFile).
 */
public final class PdfDocumentInspector {

    private static final byte[] PDF_MAGIC = {'%', 'P', 'D', 'F', '-'};
    private static final List<String> ACTIVE_CONTENT_MARKERS = List.of(
            "/JavaScript",
            "/JS",
            "/OpenAction",
            "/AA",
            "/Launch",
            "/EmbeddedFile");

    private PdfDocumentInspector() {
    }

    public static void verify(byte[] content) {
        if (content == null || content.length < PDF_MAGIC.length || !startsWith(content, PDF_MAGIC)) {
            throw new UnsupportedMediaException("The uploaded file does not match a valid PDF format.");
        }
        String ascii = new String(content, StandardCharsets.ISO_8859_1);
        for (String marker : ACTIVE_CONTENT_MARKERS) {
            if (containsPdfNameToken(ascii, marker)) {
                throw new UnsupportedMediaException(
                        "PDF files containing active content or embedded executables are not allowed.");
            }
        }
    }

    private static boolean containsPdfNameToken(String pdfText, String token) {
        int index = pdfText.indexOf(token);
        while (index >= 0) {
            int after = index + token.length();
            if (after >= pdfText.length() || isPdfDelimiter(pdfText.charAt(after))) {
                return true;
            }
            index = pdfText.indexOf(token, after);
        }
        return false;
    }

    private static boolean isPdfDelimiter(char ch) {
        return ch <= ' ' || ch == '/' || ch == '<' || ch == '>' || ch == '[' || ch == ']'
                || ch == '(' || ch == ')' || ch == '{' || ch == '}';
    }

    private static boolean startsWith(byte[] data, byte[] prefix) {
        for (int i = 0; i < prefix.length; i++) {
            if (data[i] != prefix[i]) {
                return false;
            }
        }
        return true;
    }
}
