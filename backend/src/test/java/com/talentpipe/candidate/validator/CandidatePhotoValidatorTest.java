package com.talentpipe.candidate.validator;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.talentpipe.common.exception.InvalidUploadException;
import com.talentpipe.common.exception.UnsupportedMediaException;
import com.talentpipe.common.exception.UploadLimitExceededException;
import com.talentpipe.common.storage.StorageProperties;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.mock.web.MockMultipartFile;

class CandidatePhotoValidatorTest {

    private CandidatePhotoValidator validator;

    @BeforeEach
    void setUp() {
        StorageProperties storageProperties = new StorageProperties(
                "local", "uploads", null, "ap-south-1", null, 0, 0, 2L * 1024 * 1024, 0);
        validator = new CandidatePhotoValidator(storageProperties);
    }

    @Test
    void acceptsValidImageFormats() throws IOException {
        byte[] pngBytes = tinyImage("png");
        byte[] jpegBytes = tinyImage("jpg");
        byte[] webpBytes = {0x52, 0x49, 0x46, 0x46, 0x20, 0, 0, 0, 0x57, 0x45, 0x42, 0x50};

        assertThatCode(() -> validator.validate(new MockMultipartFile("photo", "avatar.png", "image/png", pngBytes)))
                .doesNotThrowAnyException();
        assertThatCode(() -> validator.validate(new MockMultipartFile("photo", "avatar.jpg", "image/jpeg", jpegBytes)))
                .doesNotThrowAnyException();
        assertThatCode(() -> validator.validate(new MockMultipartFile("photo", "avatar.webp", "image/webp", webpBytes)))
                .doesNotThrowAnyException();
    }

    private static byte[] tinyImage(String format) throws IOException {
        BufferedImage image = new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, format, out);
        return out.toByteArray();
    }

    @Test
    void rejectsEmptyFile() {
        MockMultipartFile emptyFile = new MockMultipartFile(
                "photo",
                "avatar.png",
                "image/png",
                new byte[0]);

        assertThatThrownBy(() -> validator.validate(emptyFile))
                .isInstanceOf(InvalidUploadException.class)
                .hasMessageContaining("Photo file is empty");
    }

    @Test
    void rejectsOversizedFile() {
        byte[] bigData = new byte[(3 * 1024 * 1024)];
        bigData[0] = (byte) 0xFF;
        bigData[1] = (byte) 0xD8;
        bigData[2] = (byte) 0xFF;
        MockMultipartFile oversized = new MockMultipartFile(
                "photo",
                "avatar.jpg",
                "image/jpeg",
                bigData);

        assertThatThrownBy(() -> validator.validate(oversized))
                .isInstanceOf(UploadLimitExceededException.class)
                .hasMessageContaining("exceeds the maximum limit");
    }

    @Test
    void rejectsDisallowedMimeType() {
        MockMultipartFile file = new MockMultipartFile(
                "photo",
                "avatar.gif",
                "image/gif",
                new byte[]{1, 2, 3});

        assertThatThrownBy(() -> validator.validate(file))
                .isInstanceOf(UnsupportedMediaException.class)
                .hasMessageContaining("Unsupported photo format");
    }

    @Test
    void rejectsSvgUploadForSecurity() {
        MockMultipartFile file = new MockMultipartFile(
                "photo",
                "avatar.svg",
                "image/svg+xml",
                "<svg><script>alert(1)</script></svg>".getBytes());

        assertThatThrownBy(() -> validator.validate(file))
                .isInstanceOf(UnsupportedMediaException.class)
                .hasMessageContaining("Unsupported photo format");
    }

    @Test
    void rejectsDisallowedExtension() {
        MockMultipartFile file = new MockMultipartFile(
                "photo",
                "malicious.exe",
                "image/png",
                new byte[]{1, 2, 3});

        assertThatThrownBy(() -> validator.validate(file))
                .isInstanceOf(UnsupportedMediaException.class)
                .hasMessageContaining("Unsupported file extension");
    }

    @ParameterizedTest
    @CsvSource({
            "fake.png, image/png, PNG",
            "fake.jpg, image/jpeg, JPEG",
            "fake.webp, image/webp, WebP"
    })
    void rejectsImageWithFakeHeader(String filename, String mimeType, String expectedFormat) {
        MockMultipartFile file = new MockMultipartFile(
                "photo",
                filename,
                mimeType,
                new byte[]{1, 2, 3, 4});

        assertThatThrownBy(() -> validator.validate(file))
                .isInstanceOf(UnsupportedMediaException.class)
                .hasMessageContaining("Unsupported image format");
    }
}
