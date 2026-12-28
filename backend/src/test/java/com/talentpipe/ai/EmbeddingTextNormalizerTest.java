package com.talentpipe.ai;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class EmbeddingTextNormalizerTest {

    @Test
    void normalize_nullInput_returnsEmptyString() {
        assertThat(EmbeddingTextNormalizer.normalize(null)).isEmpty();
    }

    @Test
    void normalize_preservesLogicalNewlinesAndCollapsesHorizontalWhitespace() {
        String raw = "  Kasun   Silva\r\nSenior\t\tJava Engineer\r\n\r\n\r\n\r\nSkills:   Spring\0Boot  ";

        String result = EmbeddingTextNormalizer.normalize(raw);

        assertThat(result).isEqualTo("Kasun Silva\nSenior Java Engineer\n\nSkills: SpringBoot");
    }

    @Test
    void normalize_longTextEndingOnHighSurrogate_truncatesWithoutSplittingPair() {
        String prefix = "a".repeat(EmbeddingTextNormalizer.MAX_EMBEDDING_CHARS - 1);
        String withEmoji = prefix + "\uD83D\uDE00tail";

        String result = EmbeddingTextNormalizer.normalize(withEmoji);

        assertThat(result).hasSize(EmbeddingTextNormalizer.MAX_EMBEDDING_CHARS - 1);
        assertThat(Character.isHighSurrogate(result.charAt(result.length() - 1))).isFalse();
    }
}
