package com.talentpipe.common.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.talentpipe.common.exception.ResourceNotFoundException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class ContainedPathResolverTest {

    private static final String VALID_UUID_PNG = "11111111-1111-1111-1111-111111111111.png";

    @TempDir
    Path tempDir;

    @Test
    void resolveContained_validRelativeSegments_returnsNormalizedChild() {
        Path resolved = ContainedPathResolver.resolveContained(tempDir, "tenant", "abc", "logo");

        assertThat(resolved.startsWith(tempDir.toAbsolutePath().normalize())).isTrue();
        assertThat(resolved.endsWith(Path.of("tenant", "abc", "logo"))).isTrue();
    }

    @Test
    void resolveContained_traversalSegment_throwsNotFound() {
        assertThatThrownBy(() -> ContainedPathResolver.resolveContained(tempDir, "tenant", "..", "..", "etc"))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    void resolveContained_blankOrNullSegment_throwsNotFound(String segment) {
        assertThatThrownBy(() -> ContainedPathResolver.resolveContained(tempDir, segment))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void resolvePublicImage_existingUuidRasterFile_returnsPath() throws IOException {
        Path file = Files.write(tempDir.resolve(VALID_UUID_PNG), new byte[] {1, 2, 3});

        assertThat(ContainedPathResolver.resolvePublicImage(tempDir, VALID_UUID_PNG))
                .isEqualTo(file.toAbsolutePath().normalize());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "not-a-uuid.png",
            "11111111-1111-1111-1111-111111111111.svg",
            "11111111-1111-1111-1111-111111111111.html",
            "11111111-1111-1111-1111-111111111111.pdf",
            "../11111111-1111-1111-1111-111111111111.png",
            "11111111-1111-1111-1111-111111111111.PNG"
    })
    void isSafePublicImageName_invalidNames_returnFalse(String filename) {
        assertThat(ContainedPathResolver.isSafePublicImageName(filename)).isFalse();
        assertThatThrownBy(() -> ContainedPathResolver.resolvePublicImage(tempDir, filename))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void resolvePublicImage_directoryWithValidName_throwsNotFound() throws IOException {
        Files.createDirectories(tempDir.resolve(VALID_UUID_PNG));

        assertThatThrownBy(() -> ContainedPathResolver.resolvePublicImage(tempDir, VALID_UUID_PNG))
                .isInstanceOf(ResourceNotFoundException.class);
    }
}
