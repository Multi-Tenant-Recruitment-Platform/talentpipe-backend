package com.talentpipe.application.screening;

/**
 * The match score as SQL, for every query that shows or ranks by it: the
 * similarity of the CV's and the vacancy's embeddings, 0 to 100.
 *
 * <p>One copy, so a score reads the same on the applicant list, the pipeline
 * board and the overview.</p>
 */
public final class MatchScoreSql {

    /**
     * Fixed text over two joined rows: {@code ce} from {@code cv_embeddings}
     * and {@code je} from {@code job_embeddings}, of the same model version.
     * NULL while either is missing.
     */
    public static final String SCORE =
            "CASE WHEN ce.id IS NOT NULL AND je.id IS NOT NULL "
                    + "THEN ROUND(GREATEST(0.0, LEAST(1.0, 1.0 - (ce.embedding <=> je.embedding))) * 100)::integer END";

    private MatchScoreSql() {
        // constant only
    }
}
