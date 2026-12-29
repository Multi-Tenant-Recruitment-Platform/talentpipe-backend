package com.talentpipe.security;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Bounded fixed-window in-memory {@link RateLimitStore} with amortized pruning
 * to avoid O(n) sweeps on every request and prevent unbounded map growth.
 */
public class BoundedInMemoryRateLimitStore implements RateLimitStore {

    private static final int PRUNE_INTERVAL = 256;
    private static final int DEFAULT_MAX_KEYS = 50_000;

    private final int maxRequests;
    private final Duration window;
    private final int maxKeys;
    private final Map<String, Window> windows = new ConcurrentHashMap<>();
    private final AtomicLong operations = new AtomicLong();

    public BoundedInMemoryRateLimitStore(int maxRequests, Duration window) {
        this(maxRequests, window, DEFAULT_MAX_KEYS);
    }

    public BoundedInMemoryRateLimitStore(int maxRequests, Duration window, int maxKeys) {
        this.maxRequests = maxRequests;
        this.window = window;
        this.maxKeys = maxKeys;
    }

    @Override
    public boolean tryAcquire(String key, Instant now) {
        maybePrune(now);
        Window current = windows.get(key);
        if (current == null || current.isExpired(now)) {
            if (windows.size() >= maxKeys) {
                pruneExpired(now);
                if (windows.size() >= maxKeys) {
                    return false;
                }
            }
            current = windows.compute(key, (ignored, existing) ->
                    existing == null || existing.isExpired(now) ? new Window(now.plus(window)) : existing);
        }
        return current.count.incrementAndGet() <= maxRequests;
    }

    @Override
    public long secondsUntilReset(String key, Instant now) {
        Window current = windows.get(key);
        if (current == null || current.isExpired(now)) {
            return 0;
        }
        return Math.max(1, Duration.between(now, current.expiresAt).getSeconds());
    }

    private void maybePrune(Instant now) {
        if (operations.incrementAndGet() % PRUNE_INTERVAL == 0) {
            pruneExpired(now);
        }
    }

    private void pruneExpired(Instant now) {
        windows.values().removeIf(existing -> existing.isExpired(now));
    }

    private static final class Window {
        private final Instant expiresAt;
        private final AtomicInteger count = new AtomicInteger();

        private Window(Instant expiresAt) {
            this.expiresAt = expiresAt;
        }

        private boolean isExpired(Instant now) {
            return !now.isBefore(expiresAt);
        }
    }
}
