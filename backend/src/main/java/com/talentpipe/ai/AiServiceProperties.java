package com.talentpipe.ai;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

/**
 * Configuration properties for the Python AI microservice.
 *
 * @param baseUrl        internal Docker/HTTP base URL ({@code AI_SERVICE_URL})
 * @param timeoutSeconds HTTP read timeout in seconds ({@code AI_SERVICE_TIMEOUT})
 * @param apiKey         shared internal API key sent as {@code X-Internal-Api-Key} ({@code AI_SERVICE_API_KEY})
 */
@ConfigurationProperties(prefix = "talentpipe.ai")
public record AiServiceProperties(String baseUrl, int timeoutSeconds, String apiKey) {

    private static final String DEFAULT_BASE_URL = "http://ai-service:8000";
    private static final int DEFAULT_TIMEOUT_SECONDS = 30;

    @ConstructorBinding
    public AiServiceProperties {
        if (baseUrl == null || baseUrl.isBlank()) {
            baseUrl = DEFAULT_BASE_URL;
        }
        if (timeoutSeconds <= 0) {
            timeoutSeconds = DEFAULT_TIMEOUT_SECONDS;
        }
        if (apiKey == null) {
            apiKey = "";
        }
    }

    public AiServiceProperties(String baseUrl, int timeoutSeconds) {
        this(baseUrl, timeoutSeconds, "");
    }
}
