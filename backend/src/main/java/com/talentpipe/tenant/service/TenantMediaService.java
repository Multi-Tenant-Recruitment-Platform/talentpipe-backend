package com.talentpipe.tenant.service;

import com.talentpipe.common.exception.InvalidUploadException;
import com.talentpipe.common.exception.UploadLimitExceededException;
import com.talentpipe.common.storage.CanonicalMediaType;
import com.talentpipe.common.storage.FileStorageService;
import com.talentpipe.common.storage.StorageCleanupRequestedEvent;
import com.talentpipe.common.storage.StorageProperties;
import com.talentpipe.common.util.RasterImageInspector;
import com.talentpipe.tenant.dto.CompanyProfileResponse;
import java.io.IOException;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

/**
 * Manages company logo and cover image uploads using raster-only validation
 * (PNG, JPEG, WebP) and transactional commit/rollback storage cleanup.
 */
@Service
public class TenantMediaService {

    private static final Logger log = LoggerFactory.getLogger(TenantMediaService.class);

    private final FileStorageService storageService;
    private final TenantService tenantService;
    private final StorageProperties storageProperties;
    private final ApplicationEventPublisher eventPublisher;
    private final RasterImageInspector imageInspector = new RasterImageInspector();

    @Autowired
    public TenantMediaService(FileStorageService storageService,
                              TenantService tenantService,
                              StorageProperties storageProperties,
                              ApplicationEventPublisher eventPublisher) {
        this.storageService = storageService;
        this.tenantService = tenantService;
        this.storageProperties = storageProperties;
        this.eventPublisher = eventPublisher;
    }

    public TenantMediaService(FileStorageService storageService,
                              TenantService tenantService,
                              StorageProperties storageProperties) {
        this(storageService, tenantService, storageProperties, null);
    }

    @Transactional
    public CompanyProfileResponse uploadLogo(UUID tenantId, MultipartFile file) {
        tenantService.assertProfileEditable(tenantId);
        StoredImage stored = inspectAndStore(tenantId, "logo", file, storageProperties.maxLogoBytes(), "Logo");
        String previousUrl = tenantService.getProfile(tenantId).logoUrl();
        CompanyProfileResponse updated = tenantService.updateLogoUrl(tenantId, stored.url());
        scheduleCleanup(previousUrl, stored.url());
        log.info("Updated logo for tenant {}", tenantId);
        return updated;
    }

    @Transactional
    public CompanyProfileResponse uploadCover(UUID tenantId, MultipartFile file) {
        tenantService.assertProfileEditable(tenantId);
        StoredImage stored = inspectAndStore(tenantId, "cover", file, storageProperties.maxCoverBytes(), "Cover image");
        String previousUrl = tenantService.getProfile(tenantId).coverImageUrl();
        CompanyProfileResponse updated = tenantService.updateCoverImageUrl(tenantId, stored.url());
        scheduleCleanup(previousUrl, stored.url());
        log.info("Updated cover image for tenant {}", tenantId);
        return updated;
    }

    @Transactional
    public void deleteLogo(UUID tenantId) {
        tenantService.assertProfileEditable(tenantId);
        String previousUrl = tenantService.getProfile(tenantId).logoUrl();
        tenantService.clearLogoUrl(tenantId);
        scheduleCleanup(previousUrl, null);
        log.info("Removed logo for tenant {}", tenantId);
    }

    @Transactional
    public void deleteCover(UUID tenantId) {
        tenantService.assertProfileEditable(tenantId);
        String previousUrl = tenantService.getProfile(tenantId).coverImageUrl();
        tenantService.clearCoverImageUrl(tenantId);
        scheduleCleanup(previousUrl, null);
        log.info("Removed cover image for tenant {}", tenantId);
    }

    private StoredImage inspectAndStore(UUID tenantId, String category,
                                        MultipartFile file, long maxBytes, String label) {
        validateFilePresenceAndSize(file, maxBytes, label);
        byte[] rawBytes = readBytes(file);
        CanonicalMediaType mediaType = imageInspector.inspect(rawBytes, file.getOriginalFilename());
        byte[] sanitizedBytes = imageInspector.stripMetadata(rawBytes, mediaType);
        String safeName = "image" + mediaType.extension();
        String url = storageService.store(tenantId, category, safeName, sanitizedBytes, mediaType.mimeType());
        return new StoredImage(url);
    }

    private void validateFilePresenceAndSize(MultipartFile file, long maxBytes, String label) {
        if (file == null || file.isEmpty() || file.getSize() == 0) {
            throw new InvalidUploadException(label + " file is empty. Please select a valid image.");
        }
        if (file.getSize() > maxBytes) {
            long maxMb = maxBytes / (1024 * 1024);
            throw new UploadLimitExceededException(label + " file exceeds the " + maxMb + " MB limit");
        }
    }

    private byte[] readBytes(MultipartFile file) {
        try {
            return file.getBytes();
        } catch (IOException ex) {
            throw new InvalidUploadException("Failed to read uploaded image.");
        }
    }

    private void scheduleCleanup(String previousUrl, String newUrl) {
        if (eventPublisher != null) {
            eventPublisher.publishEvent(new StorageCleanupRequestedEvent(previousUrl, newUrl));
            return;
        }
        if (previousUrl != null && !previousUrl.isBlank()) {
            storageService.delete(previousUrl);
        }
    }

    private record StoredImage(String url) {
    }
}
