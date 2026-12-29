package com.talentpipe.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class BoundedInMemoryRateLimitStoreTest {

    @Test
    void tryAcquire_enforcesWindowLimitAndResetsAfterExpiry() {
        BoundedInMemoryRateLimitStore store = new BoundedInMemoryRateLimitStore(2, Duration.ofSeconds(60));
        Instant now = Instant.parse("2026-12-27T10:00:00Z");

        assertThat(store.tryAcquire("user-1", now)).isTrue();
        assertThat(store.tryAcquire("user-1", now.plusSeconds(1))).isTrue();
        assertThat(store.tryAcquire("user-1", now.plusSeconds(2))).isFalse();
        assertThat(store.secondsUntilReset("user-1", now.plusSeconds(2))).isEqualTo(58);
        assertThat(store.tryAcquire("user-1", now.plusSeconds(60))).isTrue();
        assertThat(store.secondsUntilReset("user-1", now.plusSeconds(125))).isZero();
    }

    @Test
    void tryAcquire_maxKeysReached_rejectsNewKeyUntilWindowExpires() {
        BoundedInMemoryRateLimitStore store = new BoundedInMemoryRateLimitStore(5, Duration.ofSeconds(30), 2);
        Instant now = Instant.parse("2026-12-27T10:00:00Z");

        assertThat(store.tryAcquire("k1", now)).isTrue();
        assertThat(store.tryAcquire("k2", now)).isTrue();
        assertThat(store.tryAcquire("k3", now)).isFalse();
        assertThat(store.tryAcquire("k3", now.plusSeconds(31))).isTrue();
    }
}
