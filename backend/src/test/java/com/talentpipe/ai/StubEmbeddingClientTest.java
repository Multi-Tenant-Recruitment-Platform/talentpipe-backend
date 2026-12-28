package com.talentpipe.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.env.MockEnvironment;

class StubEmbeddingClientTest {

    private static final EmbeddingProperties PROPS = new EmbeddingProperties("stub", "stub", 768, false);

    @ParameterizedTest
    @ValueSource(strings = {"prod", "production"})
    void constructor_refusesProductionProfiles(String profile) {
        MockEnvironment environment = new MockEnvironment().withProperty("dummy", "1");
        environment.setActiveProfiles(profile);

        assertThatThrownBy(() -> new StubEmbeddingClient(PROPS, environment))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void embed_isDeterministicAndDistinguishesIdenticalFromUnrelated() {
        StubEmbeddingClient client = new StubEmbeddingClient(PROPS, new MockEnvironment());

        EmbeddingResult first = client.embed("!Senior Java Spring Boot PostgreSQL Engineer", EmbeddingKind.CV);
        EmbeddingResult identical = client.embed("Senior Java Spring Boot PostgreSQL Engineer", EmbeddingKind.JOB);
        EmbeddingResult unrelated = client.embed("Pastry Chef Croissant Sourdough Bakery Oven", EmbeddingKind.JOB);

        assertThat(client.configuredModelVersion()).isEqualTo(StubEmbeddingClient.MODEL_VERSION);
        assertThat(dot(first.vector(), identical.vector())).isCloseTo(1.0, org.assertj.core.data.Offset.offset(1e-5));
        assertThat(dot(first.vector(), unrelated.vector())).isLessThan(0.2);
    }

    @Test
    void embed_handlesPunctuationOnlyInput() {
        StubEmbeddingClient client = new StubEmbeddingClient(PROPS, new MockEnvironment());

        EmbeddingResult result = client.embed("!!!", EmbeddingKind.CV);

        assertThat(result.vector().dimensions()).isEqualTo(768);
    }

    private static double dot(EmbeddingVector left, EmbeddingVector right) {
        float[] a = left.toArray();
        float[] b = right.toArray();
        double sum = 0.0;
        for (int index = 0; index < a.length; index++) {
            sum += a[index] * b[index];
        }
        return sum;
    }
}
