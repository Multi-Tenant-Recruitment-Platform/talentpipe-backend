package com.talentpipe.matching.scoring;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * Automatically backfills missing or stale {@code application_match_scores} rows in batches on
 * every startup without requiring {@code EmbeddingClient} or any AI calls.
 */
@Component
public class ApplicationMatchScoreBackfill implements ApplicationRunner {

    static final int DEFAULT_BATCH_SIZE = 200;
    private static final Logger log = LoggerFactory.getLogger(ApplicationMatchScoreBackfill.class);

    private final ApplicationMatchScoreRepository repository;

    public ApplicationMatchScoreBackfill(ApplicationMatchScoreRepository repository) {
        this.repository = repository;
    }

    @Override
    public void run(ApplicationArguments args) {
        int totalUpdated = backfillAll(DEFAULT_BATCH_SIZE);
        if (totalUpdated > 0) {
            log.info("Hybrid match score backfill completed: {} applications scored", totalUpdated);
        }
    }

    int backfillAll(int batchSize) {
        int total = 0;
        int batchUpdated;
        do {
            batchUpdated = repository.recomputeMissing(batchSize);
            total += batchUpdated;
        } while (batchUpdated == batchSize);
        return total;
    }
}
