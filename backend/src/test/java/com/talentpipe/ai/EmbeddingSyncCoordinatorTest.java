package com.talentpipe.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.talentpipe.ai.EmbeddingSyncTarget.PreparedInput;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

class EmbeddingSyncCoordinatorTest {

    private static final UUID TARGET_ID = UUID.randomUUID();
    private static final ContentHash HASH = Sha256ContentHasher.hash("Java Spring Boot");
    private static final String MODEL = "gemini-embedding-001";
    private static final EmbeddingResult RESULT =
            new EmbeddingResult(EmbeddingVector.of(new float[] {1.0f, 0.0f}, 2), MODEL);

    @SuppressWarnings("unchecked")
    private static ObjectProvider<EmbeddingClient> providerOf(EmbeddingClient client) {
        ObjectProvider<EmbeddingClient> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(client);
        return provider;
    }

    @SuppressWarnings("unchecked")
    private static EmbeddingSyncTarget<UUID> mockTarget() {
        return mock(EmbeddingSyncTarget.class);
    }

    @Test
    void sync_skipsWhenNoClientConfigured() {
        EmbeddingSyncCoordinator coordinator = new EmbeddingSyncCoordinator(providerOf(null));
        EmbeddingSyncTarget<UUID> target = mockTarget();

        assertThat(coordinator.sync(target, TARGET_ID)).isFalse();
        verify(target, never()).loadIfEligible(any());
    }

    @Test
    void sync_skipsWhenIneligible() {
        EmbeddingClient client = mock(EmbeddingClient.class);
        EmbeddingSyncTarget<UUID> target = mockTarget();
        when(target.loadIfEligible(TARGET_ID)).thenReturn(Optional.empty());
        EmbeddingSyncCoordinator coordinator = new EmbeddingSyncCoordinator(providerOf(client));

        assertThat(coordinator.sync(target, TARGET_ID)).isFalse();
        verify(client, never()).embed(any(), any());
    }

    @Test
    void sync_skipsAiCallWhenCurrentOrReusedByHash() {
        EmbeddingClient client = mock(EmbeddingClient.class);
        when(client.configuredModelVersion()).thenReturn(MODEL);
        EmbeddingSyncTarget<UUID> target = mockTarget();
        PreparedInput input = new PreparedInput(EmbeddingKind.CV, "Java Spring Boot", HASH);
        when(target.loadIfEligible(TARGET_ID)).thenReturn(Optional.of(input));
        when(target.isCurrent(TARGET_ID, HASH, MODEL)).thenReturn(true);
        EmbeddingSyncCoordinator coordinator = new EmbeddingSyncCoordinator(providerOf(client));

        assertThat(coordinator.sync(target, TARGET_ID)).isFalse();
        verify(client, never()).embed(any(), any());

        when(target.isCurrent(TARGET_ID, HASH, MODEL)).thenReturn(false);
        when(target.tryReuseByHash(TARGET_ID, HASH, MODEL)).thenReturn(true);

        assertThat(coordinator.sync(target, TARGET_ID)).isFalse();
        verify(client, never()).embed(any(), any());
    }

    @Test
    void sync_embedsAndSavesWhenMissingOrChanged() {
        EmbeddingClient client = mock(EmbeddingClient.class);
        when(client.configuredModelVersion()).thenReturn(MODEL);
        when(client.embed("Java Spring Boot", EmbeddingKind.JOB)).thenReturn(RESULT);
        EmbeddingSyncTarget<UUID> target = mockTarget();
        when(target.loadIfEligible(TARGET_ID))
                .thenReturn(Optional.of(new PreparedInput(EmbeddingKind.JOB, "Java Spring Boot", HASH)));
        EmbeddingSyncCoordinator coordinator = new EmbeddingSyncCoordinator(providerOf(client));

        assertThat(coordinator.sync(target, TARGET_ID)).isTrue();
        verify(target).save(TARGET_ID, HASH, RESULT);
    }

    @Test
    void sync_swallowsUnavailableAndUnexpectedErrors() {
        EmbeddingClient client = mock(EmbeddingClient.class);
        when(client.configuredModelVersion()).thenReturn(MODEL);
        when(client.embed("Java Spring Boot", EmbeddingKind.JOB))
                .thenThrow(new EmbeddingUnavailableException("down"))
                .thenThrow(new IllegalStateException("boom"));
        EmbeddingSyncTarget<UUID> target = mockTarget();
        when(target.loadIfEligible(TARGET_ID))
                .thenReturn(Optional.of(new PreparedInput(EmbeddingKind.JOB, "Java Spring Boot", HASH)));
        EmbeddingSyncCoordinator coordinator = new EmbeddingSyncCoordinator(providerOf(client));

        assertThat(coordinator.sync(target, TARGET_ID)).isFalse();
        assertThat(coordinator.sync(target, TARGET_ID)).isFalse();
        verify(target, never()).save(any(), any(), any());
    }
}
