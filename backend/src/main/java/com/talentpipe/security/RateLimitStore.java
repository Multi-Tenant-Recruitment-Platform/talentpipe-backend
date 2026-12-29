package com.talentpipe.security;

import java.time.Instant;

/**
 * Strategy abstraction for rate-limit counters so the in-memory store can be
 * swapped for Redis across replicas without changing filters or services.
 */
public interface RateLimitStore {

    boolean tryAcquire(String key, Instant now);

    long secondsUntilReset(String key, Instant now);
}
