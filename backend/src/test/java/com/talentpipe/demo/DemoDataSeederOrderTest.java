package com.talentpipe.demo;

import static org.assertj.core.api.Assertions.assertThat;

import com.talentpipe.matching.PendingEmbeddingBackfill;
import org.junit.jupiter.api.Test;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.OrderUtils;

/** On a first start the demo CVs must exist before the backfill looks for CVs to embed. */
class DemoDataSeederOrderTest {

    @Test
    void theSeederRunsBeforeTheEmbeddingBackfill() {
        assertThat(order(DemoDataSeeder.class)).isLessThan(order(PendingEmbeddingBackfill.class));
    }

    private static int order(Class<?> runner) {
        return OrderUtils.getOrder(runner, Ordered.LOWEST_PRECEDENCE);
    }
}
