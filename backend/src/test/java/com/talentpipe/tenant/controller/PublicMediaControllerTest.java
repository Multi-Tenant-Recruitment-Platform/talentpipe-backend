package com.talentpipe.tenant.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.talentpipe.common.exception.ResourceNotFoundException;
import com.talentpipe.common.storage.StorageProperties;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;

/**
 * Unit tests for {@link PublicMediaController}.
 */
class PublicMediaControllerTest {

    private static final UUID TENANT_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID OTHER_TENANT_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID CANDIDATE_ID = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private static final String FILE_UUID = "44444444-4444-4444-4444-444444444444";
    private static final String SANDBOX_CSP = "sandbox; default-src 'none'";

    @TempDir
    Path tempDir;

    private PublicMediaController controller;

    @BeforeEach
    void setUp() {
        controller = new PublicMediaController(props(tempDir));
    }

    private static StorageProperties props(Path uploadDir) {
        return new StorageProperties(
                "local", uploadDir.toString(), null, "ap-south-1", null,
                2_097_152L, 4_194_304L, 2_097_152L, 5_242_880L);
    }

    private Path writeTenantFile(UUID tenantId, String category, String filename, byte[] content) throws IOException {
        Path dir = tempDir.resolve("tenant").resolve(tenantId.toString()).resolve(category);
        Files.createDirectories(dir);
        return Files.write(dir.resolve(filename), content);
    }

    private Path writeCandidatePhoto(UUID candidateId, String filename, byte[] content) throws IOException {
        Path dir = tempDir.resolve("candidate").resolve(candidateId.toString()).resolve("photos");
        Files.createDirectories(dir);
        return Files.write(dir.resolve(filename), content);
    }

    @ParameterizedTest
    @CsvSource({
            "logo, 44444444-4444-4444-4444-444444444444.png, image/png",
            "cover, 44444444-4444-4444-4444-444444444444.jpg, image/jpeg",
            "cover, 44444444-4444-4444-4444-444444444444.jpeg, image/jpeg",
            "logo, 44444444-4444-4444-4444-444444444444.webp, image/webp"
    })
    void getTenantMedia_validRasterImage_returnsContentAndSecurityHeaders(
            String category, String filename, String expectedContentType) throws Exception {
        byte[] content = "raster-bytes".getBytes();
        writeTenantFile(TENANT_ID, category, filename, content);

        ResponseEntity<Resource> response = controller.getTenantMedia(TENANT_ID, category, filename);

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getInputStream().readAllBytes()).isEqualTo(content);
        assertThat(response.getHeaders().getFirst(HttpHeaders.CONTENT_TYPE)).isEqualTo(expectedContentType);
        assertThat(response.getHeaders().getFirst("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(response.getHeaders().getFirst("Content-Security-Policy")).isEqualTo(SANDBOX_CSP);
    }

    @Test
    void getTenantMedia_sameFilenameInDifferentTenantsOrCategories_resolvesScopedFile() throws Exception {
        String same = FILE_UUID + ".png";
        writeTenantFile(TENANT_ID, "logo", same, "tenant1-logo".getBytes());
        writeTenantFile(TENANT_ID, "cover", same, "tenant1-cover".getBytes());
        writeTenantFile(OTHER_TENANT_ID, "logo", same, "tenant2-logo".getBytes());

        ResponseEntity<Resource> logo = controller.getTenantMedia(TENANT_ID, "logo", same);
        ResponseEntity<Resource> cover = controller.getTenantMedia(TENANT_ID, "cover", same);
        ResponseEntity<Resource> other = controller.getTenantMedia(OTHER_TENANT_ID, "logo", same);

        assertThat(logo.getBody().getInputStream().readAllBytes()).isEqualTo("tenant1-logo".getBytes());
        assertThat(cover.getBody().getInputStream().readAllBytes()).isEqualTo("tenant1-cover".getBytes());
        assertThat(other.getBody().getInputStream().readAllBytes()).isEqualTo("tenant2-logo".getBytes());
    }

    @Test
    void getCandidatePhoto_validPng_returnsContentAndSecurityHeaders() throws Exception {
        String avatar = FILE_UUID + ".png";
        byte[] content = "avatar-bytes".getBytes();
        writeCandidatePhoto(CANDIDATE_ID, avatar, content);

        ResponseEntity<Resource> response = controller.getCandidatePhoto(CANDIDATE_ID, avatar);

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getInputStream().readAllBytes()).isEqualTo(content);
        assertThat(response.getHeaders().getFirst(HttpHeaders.CONTENT_TYPE)).isEqualTo("image/png");
        assertThat(response.getHeaders().getFirst("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(response.getHeaders().getFirst("Content-Security-Policy")).isEqualTo(SANDBOX_CSP);
    }

    @ParameterizedTest
    @ValueSource(strings = {"cv", "cvs", "private", "../secret", "LOGO", ""})
    void getTenantMedia_disallowedCategory_throwsNotFound(String category) throws Exception {
        writeTenantFile(TENANT_ID, "logo", "abc.png", "x".getBytes());

        assertThatThrownBy(() -> controller.getTenantMedia(TENANT_ID, category, "abc.png"))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "evil.svg",
            "evil.html",
            "evil.xhtml",
            "doc.pdf",
            "../other.png",
            "sub/abc.png",
            "..\\other.png",
            ".hidden.png",
            "abc.bin"
    })
    void getTenantMedia_disallowedOrTraversalFilename_throwsNotFound(String filename) throws Exception {
        writeTenantFile(TENANT_ID, "logo", "abc.png", "x".getBytes());

        assertThatThrownBy(() -> controller.getTenantMedia(TENANT_ID, "logo", filename))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void getTenantMedia_directoryMatchingFilename_throwsNotFound() throws Exception {
        Files.createDirectories(tempDir.resolve("tenant").resolve(TENANT_ID.toString()).resolve("logo").resolve("abc.png"));

        assertThatThrownBy(() -> controller.getTenantMedia(TENANT_ID, "logo", "abc.png"))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void getTenantMedia_missingFileOrDifferentTenant_throwsNotFound() throws Exception {
        writeTenantFile(TENANT_ID, "logo", "abc.png", "x".getBytes());

        assertThatThrownBy(() -> controller.getTenantMedia(TENANT_ID, "logo", "nope.png"))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> controller.getTenantMedia(OTHER_TENANT_ID, "logo", "abc.png"))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void getTenantMedia_svgFileOnDisk_isRefused() throws Exception {
        writeTenantFile(TENANT_ID, "logo", "legacy.svg", "<svg/>".getBytes());

        assertThatThrownBy(() -> controller.getTenantMedia(TENANT_ID, "logo", "legacy.svg"))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void getCandidatePhoto_traversalOrSvg_isRefused() throws Exception {
        writeCandidatePhoto(CANDIDATE_ID, "avatar.svg", "<svg/>".getBytes());

        assertThatThrownBy(() -> controller.getCandidatePhoto(CANDIDATE_ID, "avatar.svg"))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> controller.getCandidatePhoto(CANDIDATE_ID, "../cvs/secret.pdf"))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void relativeUploadDir_missingFile_throwsNotFound() {
        PublicMediaController relative = new PublicMediaController(props(Path.of("uploads")));

        assertThatThrownBy(() -> relative.getTenantMedia(TENANT_ID, "logo", "abc.png"))
                .isInstanceOf(ResourceNotFoundException.class);
    }
}
