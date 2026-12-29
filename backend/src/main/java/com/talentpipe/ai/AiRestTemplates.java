package com.talentpipe.ai;

import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestTemplate;

final class AiRestTemplates {

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);

    private AiRestTemplates() {
    }

    static RestTemplate build(AiServiceProperties properties, RestTemplateBuilder builder) {
        return builder
                .rootUri(properties.baseUrl())
                .additionalInterceptors(new InternalApiKeyInterceptor(properties.apiKey()))
                // Uvicorn (h11) rejects HTTP/2 h2c upgrade headers with HTTP 400.
                .requestFactory(() -> http11RequestFactory(properties.timeoutSeconds()))
                .build();
    }

    private static JdkClientHttpRequestFactory http11RequestFactory(int timeoutSeconds) {
        HttpClient httpClient = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(CONNECT_TIMEOUT)
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(Duration.ofSeconds(timeoutSeconds));
        return factory;
    }
}
