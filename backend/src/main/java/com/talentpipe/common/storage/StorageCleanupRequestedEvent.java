package com.talentpipe.common.storage;

/**
 * Domain event coordinating object-storage cleanup with DB transaction outcome:
 * {@code previousUrl} is deleted only after commit; {@code newUrl} is deleted
 * only if the transaction rolls back.
 */
public record StorageCleanupRequestedEvent(String previousUrl, String newUrl) {
}
