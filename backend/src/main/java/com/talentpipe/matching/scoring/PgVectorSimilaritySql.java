package com.talentpipe.matching.scoring;

/**
 * Shared {@code pgvector} cosine similarity SQL fragment guarding against PostgreSQL {@code NaN}
 * semantics, where {@code LEAST(1.0, 'NaN')} otherwise evaluates to {@code 1.0}.
 */
public final class PgVectorSimilaritySql {

    public static final String CLAMPED_COSINE_SCORE = """
            CASE
                WHEN (ce.embedding <=> je.embedding) IS NULL
                  OR (ce.embedding <=> je.embedding) = 'NaN'::double precision THEN 0.0
                ELSE GREATEST(0.0, LEAST(1.0, 1.0 - (ce.embedding <=> je.embedding)))
            END""";

    private PgVectorSimilaritySql() {
        // utility
    }
}
