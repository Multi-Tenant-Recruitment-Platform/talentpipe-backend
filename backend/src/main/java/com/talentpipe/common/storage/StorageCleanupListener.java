package com.talentpipe.common.storage;

import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Executes storage deletions after DB commit/rollback so a failed transaction
 * never destroys an existing image or leaves an orphaned replacement behind.
 */
@Component
public class StorageCleanupListener {

    private final FileStorageService storageService;

    public StorageCleanupListener(FileStorageService storageService) {
        this.storageService = storageService;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void deleteReplacedAfterCommit(StorageCleanupRequestedEvent event) {
        if (event.previousUrl() != null && !event.previousUrl().isBlank()) {
            storageService.delete(event.previousUrl());
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_ROLLBACK)
    public void deleteOrphanAfterRollback(StorageCleanupRequestedEvent event) {
        if (event.newUrl() != null && !event.newUrl().isBlank()) {
            storageService.delete(event.newUrl());
        }
    }
}
