package com.talentpipe.integration;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.testcontainers.DockerClientFactory;

/**
 * Without a Docker that Testcontainers can talk to, every integration test is
 * skipped and the build still passes — tenant isolation included. That is a
 * convenience on a developer's machine; on CI it must fail instead.
 */
@EnabledIfEnvironmentVariable(named = "CI", matches = "true")
class DockerInCiTest {

    @Test
    void dockerIsAvailable_soTheIntegrationTestsReallyRun() {
        assertThat(DockerClientFactory.instance().isDockerAvailable()).isTrue();
    }
}
