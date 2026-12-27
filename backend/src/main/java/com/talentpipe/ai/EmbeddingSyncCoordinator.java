package com.talentpipe.ai;

import com.talentpipe.ai.EmbeddingSyncTarget.PreparedInput;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * Composed, entity-agnostic orchestrator synchronizing embeddings without holding
 * any database transaction open across remote AI HTTP calls.
 *
 * <p>Short-circuits unchanged inputs via {@code (content_hash, model_version)} and
 * contains all embedding errors so uploads and publishes never fail.</p>
 */
@Component
public class EmbeddingSyncCoordinator {

    private static final Logger log = LoggerFactory.getLogger(EmbeddingSyncCoordinator.class);

    private final ObjectProvider<EmbeddingClient> clientProvider;

    public EmbeddingSyncCoordinator(ObjectProvider<EmbeddingClient> clientProvider) {
        this.clientProvider = clientProvider;
    }

    public <I> boolean sync(EmbeddingSyncTarget<I> target, I targetId) {
        EmbeddingClient client = clientProvider.getIfAvailable();
        if (client == null) {
            log.debug("No embedding client configured — skipping {}", targetId);
            return false;
        }
        return syncWithClient(target, targetId, client);
    }

    private <I> boolean syncWithClient(EmbeddingSyncTarget<I> target, I targetId, EmbeddingClient client) {
        try {
            return executeSync(target, targetId, client);
        } catch (EmbeddingUnavailableException ex) {
            logUnavailable(targetId, ex);
            return false;
        } catch (RuntimeException ex) {
            logUnexpected(targetId, ex);
            return false;
        }
    }

    private <I> boolean executeSync(EmbeddingSyncTarget<I> target, I targetId, EmbeddingClient client) {
        Optional<PreparedInput> maybeInput = target.loadIfEligible(targetId);
        if (maybeInput.isEmpty()) {
            return false;
        }
        PreparedInput input = maybeInput.get();
        String modelVersion = client.configuredModelVersion();
        if (isAlreadySatisfied(target, targetId, input.contentHash(), modelVersion)) {
            return false;
        }
        EmbeddingResult result = client.embed(input.canonicalText(), input.kind());
        target.save(targetId, input.contentHash(), result);
        log.info("Stored {} embedding for {} (model={})", input.kind(), targetId, result.modelVersion());
        return true;
    }

    private static <I> boolean isAlreadySatisfied(EmbeddingSyncTarget<I> target,
                                                  I targetId,
                                                  ContentHash contentHash,
                                                  String modelVersion) {
        if (target.isCurrent(targetId, contentHash, modelVersion)) {
            return true;
        }
        return target.tryReuseByHash(targetId, contentHash, modelVersion);
    }

    private static void logUnavailable(Object targetId, EmbeddingUnavailableException ex) {
        log.warn("Embedding skipped for {} ({})", targetId, ex.getClass().getSimpleName());
    }

    private static void logUnexpected(Object targetId, RuntimeException ex) {
        log.warn("Unexpected embedding error for {} ({})", targetId, ex.getClass().getSimpleName());
    }
}
