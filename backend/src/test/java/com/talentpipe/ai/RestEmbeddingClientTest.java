package com.talentpipe.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.net.SocketTimeoutException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.autoconfigure.web.client.RestClientTest;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.ResourceAccessException;

@RestClientTest(RestEmbeddingClient.class)
@EnableConfigurationProperties({AiServiceProperties.class, EmbeddingProperties.class})
@TestPropertySource(properties = {
        "talentpipe.ai.base-url=http://ai-service:8000",
        "talentpipe.ai.timeout-seconds=5",
        "talentpipe.ai.embedding.mode=remote",
        "talentpipe.ai.embedding.model=gemini-embedding-001",
        "talentpipe.ai.embedding.dimensions=2"
})
class RestEmbeddingClientTest {

    private static final String EMBED_PATH = "/api/v1/embed";

    @Autowired
    private EmbeddingClient client;

    @Autowired
    private MockRestServiceServer mockServer;

    @Test
    void embed_returnsNormalizedResultOnSuccess() {
        mockServer.expect(requestTo(EMBED_PATH))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().json("{\"text\":\"Java Spring\",\"kind\":\"cv\"}"))
                .andRespond(withSuccess(
                        "{\"embedding\":[3.0,4.0],\"model_version\":\"gemini-embedding-001\",\"dimensions\":2}",
                        MediaType.APPLICATION_JSON));

        EmbeddingResult result = client.embed("Java Spring", EmbeddingKind.CV);

        mockServer.verify();
        assertThat(client.configuredModelVersion()).isEqualTo("gemini-embedding-001");
        assertThat(result.modelVersion()).isEqualTo("gemini-embedding-001");
        assertThat(result.vector().toArray()).containsExactly(0.6f, 0.8f);
    }

    @Test
    void embed_rejectsNullArguments() {
        assertThatThrownBy(() -> client.embed(null, EmbeddingKind.CV))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> client.embed("Java", null))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void embed_translatesInvalidInput422ToEmbeddingUnavailable() {
        mockServer.expect(requestTo(EMBED_PATH))
                .andRespond(withStatus(HttpStatus.UNPROCESSABLE_ENTITY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"detail\":{\"error\":\"INVALID_INPUT\",\"message\":\"empty\"}}"));

        assertThatThrownBy(() -> client.embed("   ", EmbeddingKind.CV))
                .isInstanceOf(EmbeddingUnavailableException.class);
        mockServer.verify();
    }

    @Test
    void embed_translatesAiFailure502ToEmbeddingUnavailable() {
        mockServer.expect(requestTo(EMBED_PATH))
                .andRespond(withStatus(HttpStatus.BAD_GATEWAY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"detail\":{\"error\":\"EMBEDDING_FAILED\",\"message\":\"failed\"}}"));

        assertThatThrownBy(() -> client.embed("Java", EmbeddingKind.JOB))
                .isInstanceOf(EmbeddingUnavailableException.class);
        mockServer.verify();
    }

    @Test
    void embed_translatesTimeoutToEmbeddingUnavailable() {
        mockServer.expect(requestTo(EMBED_PATH))
                .andRespond(withException(new SocketTimeoutException("Read timed out")));

        assertThatThrownBy(() -> client.embed("Java", EmbeddingKind.JOB))
                .isInstanceOf(EmbeddingUnavailableException.class)
                .hasCauseInstanceOf(ResourceAccessException.class)
                .hasRootCauseInstanceOf(SocketTimeoutException.class);
        mockServer.verify();
    }

    @Test
    void embed_translatesEmptyAndInvalidVectorsToEmbeddingUnavailable() {
        mockServer.expect(requestTo(EMBED_PATH))
                .andRespond(withSuccess("", MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> client.embed("Java", EmbeddingKind.JOB))
                .isInstanceOf(EmbeddingUnavailableException.class);

        mockServer.reset();
        mockServer.expect(requestTo(EMBED_PATH))
                .andRespond(withSuccess(
                        "{\"embedding\":[0.0,0.0],\"model_version\":\"gemini-embedding-001\",\"dimensions\":2}",
                        MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> client.embed("Java", EmbeddingKind.JOB))
                .isInstanceOf(EmbeddingUnavailableException.class);
        mockServer.verify();
    }

    @Test
    void embed_rejectsMismatchedDimensionsWrongLengthAndBlankModelVersion() {
        mockServer.expect(requestTo(EMBED_PATH))
                .andRespond(withSuccess(
                        "{\"embedding\":[3.0,4.0],\"model_version\":\"gemini-embedding-001\",\"dimensions\":3}",
                        MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> client.embed("Java", EmbeddingKind.JOB))
                .isInstanceOf(EmbeddingUnavailableException.class);

        mockServer.reset();
        mockServer.expect(requestTo(EMBED_PATH))
                .andRespond(withSuccess(
                        "{\"embedding\":[1.0,2.0,3.0],\"model_version\":\"gemini-embedding-001\",\"dimensions\":2}",
                        MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> client.embed("Java", EmbeddingKind.JOB))
                .isInstanceOf(EmbeddingUnavailableException.class);

        mockServer.reset();
        mockServer.expect(requestTo(EMBED_PATH))
                .andRespond(withSuccess(
                        "{\"embedding\":[3.0,4.0],\"model_version\":\"   \",\"dimensions\":2}",
                        MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> client.embed("Java", EmbeddingKind.JOB))
                .isInstanceOf(EmbeddingUnavailableException.class);
        mockServer.verify();
    }
}
