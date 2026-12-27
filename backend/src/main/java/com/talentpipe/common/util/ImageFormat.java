package com.talentpipe.common.util;

import java.util.Arrays;
import java.util.Optional;

/**
 * The image formats a public picture may be stored in, recognised by the
 * file's own signature.
 *
 * <p>The declared type and the file name both come from the client, so neither
 * decides how a file is stored or served. SVG is left out on purpose: it can
 * carry scripts, and pictures are served from the application's own origin.</p>
 */
public enum ImageFormat {

    PNG("image/png", ".png") {
        @Override
        boolean matches(byte[] data) {
            return startsWith(data, 0, 0x89, 'P', 'N', 'G');
        }
    },
    JPEG("image/jpeg", ".jpg") {
        @Override
        boolean matches(byte[] data) {
            return startsWith(data, 0, 0xFF, 0xD8, 0xFF);
        }
    },
    WEBP("image/webp", ".webp") {
        @Override
        boolean matches(byte[] data) {
            return startsWith(data, 0, 'R', 'I', 'F', 'F') && startsWith(data, 8, 'W', 'E', 'B', 'P');
        }
    };

    private final String contentType;
    private final String extension;

    ImageFormat(String contentType, String extension) {
        this.contentType = contentType;
        this.extension = extension;
    }

    abstract boolean matches(byte[] data);

    /** The format the content really is, or empty when it is none of these. */
    public static Optional<ImageFormat> detect(byte[] data) {
        return Arrays.stream(values()).filter(format -> format.matches(data)).findFirst();
    }

    public String contentType() {
        return contentType;
    }

    /** With the leading dot. */
    public String extension() {
        return extension;
    }

    private static boolean startsWith(byte[] data, int offset, int... signature) {
        if (data.length < offset + signature.length) {
            return false;
        }
        for (int i = 0; i < signature.length; i++) {
            if ((data[offset + i] & 0xFF) != signature[i]) {
                return false;
            }
        }
        return true;
    }
}
