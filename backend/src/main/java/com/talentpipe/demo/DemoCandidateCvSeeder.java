package com.talentpipe.demo;

import com.talentpipe.candidate.entity.CandidateCv;
import com.talentpipe.candidate.repository.CandidateCvRepository;
import com.talentpipe.common.storage.FileStorageService;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Persists extracted active CV records and valid single-page PDF documents for
 * seeded demo candidates so embedding generation and vector matching run end to end.
 */
@Component
@Profile("demo")
public class DemoCandidateCvSeeder {

    private static final String MIME_PDF = "application/pdf";
    private static final String CANDIDATE_DEFAULT = "candidate";

    private final CandidateCvRepository cvRepository;
    private final FileStorageService storageService;

    public DemoCandidateCvSeeder(CandidateCvRepository cvRepository,
                                 FileStorageService storageService) {
        this.cvRepository = cvRepository;
        this.storageService = storageService;
    }

    /** Creates an active, pre-extracted PDF CV for a seeded candidate. */
    public CandidateCv seedActiveCv(UUID candidateId, String fullName, String email) {
        String cvText = DemoCandidateCvProfiles.cvTextFor(email, fullName);
        byte[] pdfBytes = renderMinimalPdf(cvText);
        String fileName = slugFileName(fullName);
        String storageKey = storageService.store(CANDIDATE_DEFAULT, candidateId, "cvs", fileName, pdfBytes, MIME_PDF);
        CandidateCv cv = new CandidateCv(
                candidateId, fileName, storageKey, MIME_PDF, pdfBytes.length, sha256Hex(pdfBytes), 1);
        cv.recordExtraction(cvText, false, Instant.now());
        return cvRepository.save(cv);
    }

    private static String slugFileName(String fullName) {
        String slug = toSlug(fullName);
        return (slug.isEmpty() ? CANDIDATE_DEFAULT : slug) + "-cv.pdf";
    }

    private static String toSlug(String fullName) {
        if (fullName == null) {
            return "";
        }
        String lower = fullName.toLowerCase(Locale.ROOT);
        StringBuilder slug = new StringBuilder(lower.length());
        boolean pendingDash = false;
        for (int i = 0; i < lower.length(); i++) {
            char ch = lower.charAt(i);
            if ((ch >= 'a' && ch <= 'z') || (ch >= '0' && ch <= '9')) {
                if (pendingDash && !slug.isEmpty()) {
                    slug.append('-');
                }
                slug.append(ch);
                pendingDash = false;
            } else {
                pendingDash = true;
            }
        }
        return slug.toString();
    }

    private static String sha256Hex(byte[] bytes) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    /** Generates a compact, standards-valid PDF containing readable text lines. */
    static byte[] renderMinimalPdf(String text) {
        String streamBody = buildTextStream(text);
        int streamLen = streamBody.getBytes(StandardCharsets.US_ASCII).length;
        String pageObj = """
                3 0 obj
                << /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Resources << /Font << /F1 4 0 R >> >> /Contents 5 0 R >>
                endobj
                """;
        List<String> objects = List.of(
                "1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n",
                "2 0 obj\n<< /Type /Pages /Kids [3 0 R] /Count 1 >>\nendobj\n",
                pageObj,
                "4 0 obj\n<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>\nendobj\n",
                "5 0 obj\n<< /Length " + streamLen + " >>\nstream\n" + streamBody + "\nendstream\nendobj\n");
        return assemblePdfDocument(objects);
    }

    private static String buildTextStream(String text) {
        StringBuilder sb = new StringBuilder("BT\n/F1 10 Tf\n40 750 Td\n13 TL\n");
        for (String line : text.split("\\R")) {
            appendWrappedLines(sb, escapePdfString(line));
        }
        sb.append("ET");
        return sb.toString();
    }

    private static void appendWrappedLines(StringBuilder sb, String asciiLine) {
        if (asciiLine.isEmpty()) {
            sb.append("() Tj\nT*\n");
            return;
        }
        int start = 0;
        while (start < asciiLine.length()) {
            int end = wrapEndIndex(asciiLine, start, 85);
            sb.append('(').append(asciiLine, start, end).append(") Tj\nT*\n");
            start = (end < asciiLine.length() && asciiLine.charAt(end) == ' ') ? end + 1 : end;
        }
    }

    private static int wrapEndIndex(String line, int start, int maxWidth) {
        int limit = Math.min(start + maxWidth, line.length());
        if (limit == line.length()) {
            return limit;
        }
        int lastSpace = line.lastIndexOf(' ', limit);
        return lastSpace > start ? lastSpace : limit;
    }

    private static String escapePdfString(String raw) {
        String ascii = raw.replace("–", "-").replace("—", "-").replace("’", "'").replaceAll("[^\\x20-\\x7E]", " ");
        return ascii.replace("\\", "\\\\").replace("(", "\\(").replace(")", "\\)");
    }

    private static byte[] assemblePdfDocument(List<String> objects) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        writeAscii(out, "%PDF-1.4\n");
        List<Integer> offsets = new ArrayList<>();
        for (String object : objects) {
            offsets.add(out.size());
            writeAscii(out, object);
        }
        int xrefOffset = out.size();
        writeAscii(out, "xref\n0 " + (objects.size() + 1) + "\n0000000000 65535 f \n");
        for (int offset : offsets) {
            writeAscii(out, String.format(Locale.ROOT, "%010d 00000 n ", offset) + '\n');
        }
        writeAscii(out, "trailer\n<< /Size " + (objects.size() + 1)
                + " /Root 1 0 R >>\nstartxref\n" + xrefOffset + "\n%%EOF\n");
        return out.toByteArray();
    }

    private static void writeAscii(ByteArrayOutputStream out, String content) {
        out.writeBytes(content.getBytes(StandardCharsets.US_ASCII));
    }
}
