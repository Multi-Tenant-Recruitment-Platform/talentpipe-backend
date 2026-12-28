package com.talentpipe.matching;

import com.talentpipe.ai.EmbeddingBackfillSource;
import com.talentpipe.ai.EmbeddingClient;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Idempotently populates missing embeddings across registered {@link EmbeddingBackfillSource}
 * beans on startup when {@code talentpipe.ai.embedding.backfill=true}.
 */
@Component
@ConditionalOnProperty(name = "talentpipe.ai.embedding.backfill", havingValue = "true")
public class PendingEmbeddingBackfill implements ApplicationRunner {

    private static final int DEFAULT_BATCH_LIMIT = 500;
    private static final Logger log = LoggerFactory.getLogger(PendingEmbeddingBackfill.class);

    private final ObjectProvider<EmbeddingClient> clientProvider;
    private final List<EmbeddingBackfillSource> sources;

    public PendingEmbeddingBackfill(ObjectProvider<EmbeddingClient> clientProvider,
                                    List<EmbeddingBackfillSource> sources) {
        this.clientProvider = clientProvider;
        this.sources = sources;
    }

    @Override
    public void run(ApplicationArguments args) {
        EmbeddingClient client = clientProvider.getIfAvailable();
        if (client == null) {
            log.info("Embedding backfill skipped: no embedding client configured.");
            return;
        }
        String modelVersion = client.configuredModelVersion();
        for (EmbeddingBackfillSource source : sources) {
            int updated = source.backfillMissing(modelVersion, DEFAULT_BATCH_LIMIT);
            if (log.isInfoEnabled()) {
                log.info("Embedding backfill processed {}: {} updated", source.sourceName(), updated);
            }
        }
    }
}
