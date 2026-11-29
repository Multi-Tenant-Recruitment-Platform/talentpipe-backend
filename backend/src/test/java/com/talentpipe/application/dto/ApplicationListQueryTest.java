package com.talentpipe.application.dto;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ApplicationListQueryTest {

    @Test
    void normalizesSortPageAndSizeBoundsCleanly() {
        ApplicationListQuery blankDefaults = new ApplicationListQuery("   ", null, null, null);
        assertThat(blankDefaults.sortOrDefault()).isEqualTo("score");
        assertThat(blankDefaults.safePage()).isZero();
        assertThat(blankDefaults.safeSize()).isEqualTo(ApplicationListQuery.DEFAULT_SIZE);

        ApplicationListQuery clamped = new ApplicationListQuery(" newest ", "APPLIED", -5, 0);
        assertThat(clamped.sortOrDefault()).isEqualTo("newest");
        assertThat(clamped.safePage()).isZero();
        assertThat(clamped.safeSize()).isEqualTo(1);

        ApplicationListQuery upperBounded = new ApplicationListQuery(null, null, 20_000, 500);
        assertThat(upperBounded.sortOrDefault()).isEqualTo("score");
        assertThat(upperBounded.safePage()).isEqualTo(ApplicationListQuery.MAX_PAGE);
        assertThat(upperBounded.safeSize()).isEqualTo(ApplicationListQuery.MAX_SIZE);
    }
}
