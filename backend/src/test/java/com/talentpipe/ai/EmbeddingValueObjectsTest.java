package com.talentpipe.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class EmbeddingValueObjectsTest {

    @Test
    void embeddingProperties_suppliesDefaultsAndPreservesValues() {
        EmbeddingProperties defaults = new EmbeddingProperties("  ", null, 0, false);
        assertThat(defaults.mode()).isEqualTo("remote");
        assertThat(defaults.model()).isEqualTo("gemini-embedding-001");
        assertThat(defaults.dimensions()).isEqualTo(768);
        assertThat(defaults.backfill()).isFalse();

        EmbeddingProperties explicit = new EmbeddingProperties("stub", "custom-model", 1536, true);
        assertThat(explicit.mode()).isEqualTo("stub");
        assertThat(explicit.model()).isEqualTo("custom-model");
        assertThat(explicit.dimensions()).isEqualTo(1536);
        assertThat(explicit.backfill()).isTrue();
    }

    @Test
    void contentHash_acceptsLowercaseSha256Hex() {
        ContentHash hashed = Sha256ContentHasher.hash("Senior Java Engineer");

        assertThat(hashed.value()).hasSize(64).matches("^[0-9a-f]{64}$");
        assertThat(hashed).isEqualTo(Sha256ContentHasher.hash("Senior Java Engineer"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "short", "ZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZ"})
    void contentHash_rejectsInvalidHex(String invalid) {
        assertThatThrownBy(() -> new ContentHash(invalid))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void textNormalizer_stripsNullsCollapsesWhitespaceAndPreservesSurrogates() {
        assertThat(EmbeddingTextNormalizer.normalize(null)).isEmpty();
        assertThat(EmbeddingTextNormalizer.normalize("Java\0\n\t  Spring   Boot"))
                .isEqualTo("Java\nSpring Boot");

        String prefix = "a".repeat(EmbeddingTextNormalizer.MAX_EMBEDDING_CHARS - 1);
        String withEmojiAtBoundary = prefix + "\uD83D\uDE80tail";
        String bounded = EmbeddingTextNormalizer.normalize(withEmojiAtBoundary);

        assertThat(bounded).hasSize(EmbeddingTextNormalizer.MAX_EMBEDDING_CHARS - 1);
    }

    @Test
    void embeddingVector_normalizesAndFormatsLiteralWithoutLeakingValuesInToString() {
        EmbeddingVector fromList = EmbeddingVector.of(List.of(3.0, 4.0), 2);
        EmbeddingVector fromArray = EmbeddingVector.of(new float[] {6.0f, 8.0f}, 2);

        assertThat(fromList.dimensions()).isEqualTo(2);
        assertThat(fromList).isEqualTo(fromArray).hasSameHashCodeAs(fromArray);
        assertThat(fromList.toArray()).containsExactly(0.6f, 0.8f);
        assertThat(fromList.toPgVectorLiteral()).isEqualTo("[0.6,0.8]");
        assertThat(fromList).hasToString("EmbeddingVector[dimensions=2]");
        assertThat(fromList.equals(null)).isFalse();
        assertThat(fromList.equals("other")).isFalse();
    }

    @Test
    void embeddingVector_rejectsInvalidShapesAndValues() {
        List<Double> wrongShape = List.of(1.0);
        List<Double> withNaN = List.of(1.0, Double.NaN);
        List<Double> validList = List.of(1.0, 2.0);
        float[] zeroVector = {0.0f, 0.0f};
        float[] infiniteVector = {Float.POSITIVE_INFINITY, 1.0f};

        assertThatThrownBy(() -> EmbeddingVector.of(wrongShape, 2))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> EmbeddingVector.of(withNaN, 2))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> EmbeddingVector.of(zeroVector, 2))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> EmbeddingVector.of(infiniteVector, 2))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> EmbeddingVector.of(validList, 0))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void embeddingResultAndKind_validateContracts() {
        EmbeddingVector vector = EmbeddingVector.of(new float[] {1.0f, 0.0f}, 2);
        EmbeddingResult result = new EmbeddingResult(vector, "gemini-embedding-001");

        assertThat(result.modelVersion()).isEqualTo("gemini-embedding-001");
        assertThat(EmbeddingKind.CV.wireValue()).isEqualTo("cv");
        assertThat(EmbeddingKind.JOB.wireValue()).isEqualTo("job");
        assertThatThrownBy(() -> new EmbeddingResult(vector, "  "))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
