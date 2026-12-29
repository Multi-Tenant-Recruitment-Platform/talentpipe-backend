package com.talentpipe.demo;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.env.MockEnvironment;

class DemoProfileProdGuardTest {

    @ParameterizedTest
    @ValueSource(strings = {"prod", "production"})
    void constructor_demoCombinedWithProd_throwsIllegalState(String prodProfile) {
        MockEnvironment env = new MockEnvironment().withProperty("dummy", "1");
        env.setActiveProfiles("demo", prodProfile);

        assertThatThrownBy(() -> new DemoProfileProdGuard(env))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("demo");
    }

    @Test
    void constructor_demoWithDev_succeeds() {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("demo", "dev");

        assertThatCode(() -> new DemoProfileProdGuard(env)).doesNotThrowAnyException();
    }
}
