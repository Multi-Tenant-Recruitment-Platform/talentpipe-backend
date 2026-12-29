package com.talentpipe.ai;

import java.io.IOException;
import org.springframework.http.HttpRequest;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;

/**
 * Attaches the shared internal service API key header to outbound AI microservice calls.
 */
final class InternalApiKeyInterceptor implements ClientHttpRequestInterceptor {

    static final String HEADER_NAME = "X-Internal-Api-Key";

    private final String apiKey;

    InternalApiKeyInterceptor(String apiKey) {
        this.apiKey = apiKey == null ? "" : apiKey;
    }

    @Override
    public ClientHttpResponse intercept(HttpRequest request, byte[] body,
                                        ClientHttpRequestExecution execution) throws IOException {
        if (!apiKey.isBlank()) {
            request.getHeaders().set(HEADER_NAME, apiKey);
        }
        return execution.execute(request, body);
    }
}
