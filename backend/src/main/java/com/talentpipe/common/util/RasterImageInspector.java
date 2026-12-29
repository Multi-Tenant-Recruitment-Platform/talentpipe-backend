package com.talentpipe.common.util;

import com.talentpipe.common.exception.UnsupportedMediaException;
import com.talentpipe.common.storage.CanonicalMediaType;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Iterator;
import java.util.Optional;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;

/**
 * Pure raster image inspector enforcing magic bytes (PNG, JPEG, WebP) and
 * dimension/pixel-count caps to block decompression bombs, plus metadata stripping.
 * SVG is deliberately excluded to prevent same-origin stored XSS.
 */
public final class RasterImageInspector implements FileContentInspector {

    private static final byte[] PNG_MAGIC = {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};
    private static final byte[] JPEG_MAGIC = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF};
    private static final byte[] RIFF_MAGIC = {0x52, 0x49, 0x46, 0x46};
    private static final byte[] WEBP_MAGIC = {0x57, 0x45, 0x42, 0x50};
    private static final int MAX_DIMENSION_PX = 8_192;
    private static final long MAX_TOTAL_PIXELS = 25_000_000L;

    @Override
    public CanonicalMediaType inspect(byte[] content, String originalFilename) {
        CanonicalMediaType detected = detectMagicType(content)
                .orElseThrow(() -> new UnsupportedMediaException(
                        "Unsupported image format. Allowed formats: PNG, JPEG, WebP."));
        verifyDimensionsIfReadable(content, detected);
        return detected;
    }

    public Optional<CanonicalMediaType> detectMagicType(byte[] header) {
        if (header == null || header.length < 4) {
            return Optional.empty();
        }
        if (matchesAt(header, PNG_MAGIC, 0)) {
            return Optional.of(CanonicalMediaType.PNG);
        }
        if (matchesAt(header, JPEG_MAGIC, 0)) {
            return Optional.of(CanonicalMediaType.JPEG);
        }
        if (header.length >= 12 && matchesAt(header, RIFF_MAGIC, 0) && matchesAt(header, WEBP_MAGIC, 8)) {
            return Optional.of(CanonicalMediaType.WEBP);
        }
        return Optional.empty();
    }

    /** Re-encodes PNG/JPEG via ImageIO to strip EXIF/GPS metadata and trailing polyglot bytes. */
    public byte[] stripMetadata(byte[] content, CanonicalMediaType mediaType) {
        if (mediaType != CanonicalMediaType.PNG && mediaType != CanonicalMediaType.JPEG) {
            return content;
        }
        try (ByteArrayInputStream in = new ByteArrayInputStream(content);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            BufferedImage image = ImageIO.read(in);
            if (image == null) {
                return content;
            }
            String format = mediaType == CanonicalMediaType.PNG ? "png" : "jpg";
            if (!ImageIO.write(image, format, out)) {
                return content;
            }
            return out.toByteArray();
        } catch (IOException ex) {
            throw new UnsupportedMediaException("Image content could not be processed safely.");
        }
    }

    private void verifyDimensionsIfReadable(byte[] content, CanonicalMediaType mediaType) {
        if (mediaType == CanonicalMediaType.WEBP) {
            return;
        }
        try (ImageInputStream stream = ImageIO.createImageInputStream(new ByteArrayInputStream(content))) {
            if (stream == null) {
                return;
            }
            Iterator<ImageReader> readers = ImageIO.getImageReaders(stream);
            if (!readers.hasNext()) {
                return;
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(stream, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                checkBounds(width, height);
            } finally {
                reader.dispose();
            }
        } catch (IOException ex) {
            throw new UnsupportedMediaException("The uploaded image could not be decoded.");
        }
    }

    private static void checkBounds(int width, int height) {
        if (width <= 0 || height <= 0
                || width > MAX_DIMENSION_PX
                || height > MAX_DIMENSION_PX
                || (long) width * height > MAX_TOTAL_PIXELS) {
            throw new UnsupportedMediaException("Image dimensions exceed allowed limits.");
        }
    }

    private static boolean matchesAt(byte[] data, byte[] pattern, int offset) {
        if (data.length < offset + pattern.length) {
            return false;
        }
        for (int i = 0; i < pattern.length; i++) {
            if (data[offset + i] != pattern[i]) {
                return false;
            }
        }
        return true;
    }
}
