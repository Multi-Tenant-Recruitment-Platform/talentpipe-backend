package com.talentpipe.common.util;

import com.talentpipe.common.exception.UnsupportedMediaException;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import javax.xml.XMLConstants;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;

/**
 * Verifies DOCX archives use the {@code PK\x03\x04} signature, contain required
 * OOXML parts, omit macros and DTD/ENTITY declarations, and stay within streamed
 * decompression limits (preventing spoofed ZIP-header bombs).
 *
 * <p>External relationships (local templates, {@code tel:}, bare domains,
 * {@code mailto:} with spaces, local file links) and embedded charts under
 * {@code word/embeddings/} are ignored rather than rejected, because extraction
 * reads XML text only and never fetches or executes linked resources.</p>
 */
public final class DocxArchiveInspector {

    private static final byte[] ZIP_LOCAL_HEADER = {0x50, 0x4B, 0x03, 0x04};
    private static final Set<String> REQUIRED_PARTS = Set.of("[Content_Types].xml", "word/document.xml");
    private static final String MACRO_PART = "word/vbaProject.bin";
    private static final String UNSAFE_XML_MESSAGE = "DOCX archive contains unsafe XML constructs.";
    private static final int MAX_ENTRIES = 200;
    private static final long MAX_ENTRY_BYTES = 10L * 1024 * 1024;
    private static final long MAX_TOTAL_BYTES = 25L * 1024 * 1024;
    private static final int MAX_RELS_BYTES = 1024 * 1024;
    private static final int BUFFER_SIZE = 16 * 1024;

    private DocxArchiveInspector() {
    }

    public static void verify(byte[] content) {
        if (content == null || content.length < ZIP_LOCAL_HEADER.length || !startsWith(content, ZIP_LOCAL_HEADER)) {
            throw new UnsupportedMediaException("The uploaded file does not match a valid DOCX format.");
        }
        Set<String> names = new HashSet<>();
        long totalRead = 0;
        byte[] buffer = new byte[BUFFER_SIZE];
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(content))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                validateEntryName(entry.getName(), names);
                totalRead += readBoundedEntry(zip, entry.getName(), buffer);
                if (totalRead > MAX_TOTAL_BYTES) {
                    throw new UnsupportedMediaException("DOCX archive uncompressed content exceeds allowed limit.");
                }
                zip.closeEntry();
            }
        } catch (IOException ex) {
            throw new UnsupportedMediaException("The uploaded DOCX archive could not be read safely.");
        }
        if (!names.containsAll(REQUIRED_PARTS)) {
            throw new UnsupportedMediaException("The uploaded file is not a valid DOCX document.");
        }
    }

    private static void validateEntryName(String name, Set<String> seen) {
        if (seen.size() >= MAX_ENTRIES) {
            throw new UnsupportedMediaException("DOCX archive contains too many entries.");
        }
        if (!seen.add(name)) {
            throw new UnsupportedMediaException("DOCX archive contains duplicate entries.");
        }
        if (MACRO_PART.equalsIgnoreCase(name)) {
            throw new UnsupportedMediaException("DOCX files containing macros are not allowed.");
        }
    }

    private static long readBoundedEntry(ZipInputStream zip, String name, byte[] buffer) throws IOException {
        String lowerName = name.toLowerCase(Locale.ROOT);
        boolean isRels = lowerName.endsWith(".rels");
        boolean isXml = isRels || lowerName.endsWith(".xml");
        ByteArrayOutputStream relsOut = isRels ? new ByteArrayOutputStream() : null;
        long entryRead = 0;
        String tail = "";
        int read;
        while ((read = zip.read(buffer)) != -1) {
            entryRead += read;
            if (entryRead > MAX_ENTRY_BYTES) {
                throw new UnsupportedMediaException("DOCX archive entry exceeds allowed uncompressed size.");
            }
            if (isXml) {
                String window = tail + new String(buffer, 0, read, StandardCharsets.UTF_8);
                checkUnsafeDeclarations(window);
                tail = window.length() > 32 ? window.substring(window.length() - 32) : window;
            }
            if (relsOut != null) {
                appendRelsBytes(relsOut, buffer, read);
            }
        }
        if (relsOut != null && relsOut.size() > 0) {
            verifyWellFormedRels(relsOut.toByteArray());
        }
        return entryRead;
    }

    private static void appendRelsBytes(ByteArrayOutputStream relsOut, byte[] buffer, int read) {
        if (relsOut.size() + read > MAX_RELS_BYTES) {
            throw new UnsupportedMediaException("DOCX relationship entry exceeds allowed size.");
        }
        relsOut.write(buffer, 0, read);
    }

    private static void checkUnsafeDeclarations(String window) {
        String upper = window.toUpperCase(Locale.ROOT);
        if (upper.contains("<!DOCTYPE") || upper.contains("<!ENTITY")) {
            throw new UnsupportedMediaException(UNSAFE_XML_MESSAGE);
        }
    }

    private static void verifyWellFormedRels(byte[] relsBytes) {
        XMLInputFactory factory = createHardenedXmlFactory();
        try {
            XMLStreamReader reader = factory.createXMLStreamReader(new ByteArrayInputStream(relsBytes));
            try {
                while (reader.hasNext()) {
                    if (reader.next() == XMLStreamConstants.DTD) {
                        throw new UnsupportedMediaException(UNSAFE_XML_MESSAGE);
                    }
                }
            } finally {
                reader.close();
            }
        } catch (XMLStreamException ex) {
            throw new UnsupportedMediaException(UNSAFE_XML_MESSAGE);
        }
    }

    private static XMLInputFactory createHardenedXmlFactory() {
        XMLInputFactory factory = XMLInputFactory.newInstance();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, Boolean.FALSE);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, Boolean.FALSE);
        factory.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        return factory;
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
