package com.talentpipe.tenant.service;

import com.talentpipe.common.exception.InvalidRequestException;
import com.talentpipe.common.exception.UnsupportedMediaException;
import com.talentpipe.common.storage.FileStorageService;
import com.talentpipe.common.storage.StorageProperties;
import com.talentpipe.common.util.ImageFormat;
import com.talentpipe.common.util.TransactionOutcome;
import com.talentpipe.tenant.dto.CompanyProfileResponse;
import java.io.IOException;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

/**
 * Handles image upload and deletion for tenant logos and cover images.
 *
 * <p>Responsibilities:</p>
 * <ol>
 *   <li>Accept only PNG, JPEG and WebP, judged by the content and not by what
 *       the client says it is (see {@link ImageFormat}).</li>
 *   <li>Validate file size against per-category limits.</li>
 *   <li>Delegate storage to {@link FileStorageService} (local or S3).</li>
 *   <li>Delete the old file once the replacement is committed.</li>
 *   <li>Update the tenant entity's URL field via {@link TenantService}.</li>
 *   <li>Return the full {@link CompanyProfileResponse} after update so the
 *       frontend can rehydrate state in a single round-trip.</li>
 * </ol>
 *
 * <p>Authorization (role + tenant scope) is enforced in the controller
 * before these methods are called. This service trusts that the {@code tenantId}
 * is already verified.</p>
 *
 * <p>Business rule: images are part of the editable company profile, so every
 * mutating method here calls {@code TenantService.assertProfileEditable}
 * first — a suspended tenant may not change its logo or cover any more than it
 * may edit {@code name} or {@code description} (see
 * {@code TenantService.requireEditableTenant}).</p>
 */
@Service
public class TenantMediaService {

    private static final Set<String> ALLOWED_MIME_TYPES = Set.of(
            "image/png",
            "image/jpeg",
            "image/webp"
    );

    private static final String ALLOWED = "Allowed types: image/png, image/jpeg, image/webp";

    private final FileStorageService storageService;
    private final TenantService tenantService;
    private final StorageProperties storageProperties;

    public TenantMediaService(FileStorageService storageService,
                               TenantService tenantService,
                               StorageProperties storageProperties) {
        this.storageService = storageService;
        this.tenantService = tenantService;
        this.storageProperties = storageProperties;
    }

    /**
     * Uploads a new company logo for the given tenant.
     * If a logo already exists it is replaced (old file deleted from storage).
     *
     * @param tenantId owning tenant (from JWT)
     * @param file     the uploaded multipart file
     * @return the full company profile with the new {@code logoUrl}
     * @throws UnsupportedMediaException if the file is not a PNG, JPEG or WebP image
     * @throws InvalidRequestException   if the file exceeds the logo size limit
     */
    @Transactional
    public CompanyProfileResponse uploadLogo(UUID tenantId, MultipartFile file) {
        tenantService.assertProfileEditable(tenantId);
        validateMimeType(file);
        validateSize(file, storageProperties.maxLogoBytes(), "Logo");

        String previous = tenantService.getProfile(tenantId).logoUrl();
        String url = storeFile(tenantId, "logo", file);
        deleteOnCommit(previous);
        return tenantService.updateLogoUrl(tenantId, url);
    }

    /**
     * Uploads a new cover image for the given tenant.
     * If a cover image already exists it is replaced.
     *
     * @param tenantId owning tenant (from JWT)
     * @param file     the uploaded multipart file
     * @return the full company profile with the new {@code coverImageUrl}
     */
    @Transactional
    public CompanyProfileResponse uploadCover(UUID tenantId, MultipartFile file) {
        tenantService.assertProfileEditable(tenantId);
        validateMimeType(file);
        validateSize(file, storageProperties.maxCoverBytes(), "Cover image");

        String previous = tenantService.getProfile(tenantId).coverImageUrl();
        String url = storeFile(tenantId, "cover", file);
        deleteOnCommit(previous);
        return tenantService.updateCoverImageUrl(tenantId, url);
    }

    /**
     * Removes the current logo. Idempotent — safe to call when no logo exists.
     *
     * @param tenantId owning tenant (from JWT)
     */
    @Transactional
    public void deleteLogo(UUID tenantId) {
        tenantService.assertProfileEditable(tenantId);
        deleteOnCommit(tenantService.getProfile(tenantId).logoUrl());
        tenantService.clearLogoUrl(tenantId);
    }

    /**
     * Removes the current cover image. Idempotent.
     *
     * @param tenantId owning tenant (from JWT)
     */
    @Transactional
    public void deleteCover(UUID tenantId) {
        tenantService.assertProfileEditable(tenantId);
        deleteOnCommit(tenantService.getProfile(tenantId).coverImageUrl());
        tenantService.clearCoverImageUrl(tenantId);
    }

    // ---------------------------------------------------------------- private

    private void validateMimeType(MultipartFile file) {
        String contentType = file.getContentType();
        if (contentType == null || !ALLOWED_MIME_TYPES.contains(contentType)) {
            throw new UnsupportedMediaException(
                    "Unsupported file type: '" + contentType
                    + "'. " + ALLOWED);
        }
    }

    private void validateSize(MultipartFile file, long maxBytes, String label) {
        if (file.getSize() > maxBytes) {
            long maxMb = maxBytes / (1024 * 1024);
            throw new InvalidRequestException(
                    label + " file exceeds the " + maxMb + " MB limit");
        }
    }

    private String storeFile(UUID tenantId, String category, MultipartFile file) {
        byte[] data;
        try {
            data = file.getBytes();
        } catch (IOException e) {
            throw new IllegalStateException("Failed to read uploaded file", e);
        }
        ImageFormat format = ImageFormat.detect(data)
                .orElseThrow(() -> new UnsupportedMediaException("This file is not a valid image. " + ALLOWED));
        String url = storageService.store(
                tenantId, category, category + format.extension(), data, format.contentType());
        TransactionOutcome.afterRollback(() -> storageService.delete(url));
        return url;
    }

    /** The old file goes only once nothing points at it any more. */
    private void deleteOnCommit(String url) {
        if (url != null) {
            TransactionOutcome.afterCommit(() -> storageService.delete(url));
        }
    }
}
