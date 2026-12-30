package com.talentpipe.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;

class RestCvDetailsExtractorTest {

    private MockRestServiceServer server;
    private RestCvDetailsExtractor extractor;

    @BeforeEach
    void setUp() {
        extractor = new RestCvDetailsExtractor(
                new AiServiceProperties("http://ai-service:8000", 10),
                new RestTemplateBuilder());
        RestTemplate restTemplate = (RestTemplate) ReflectionTestUtils.getField(extractor, "restTemplate");
        server = MockRestServiceServer.createServer(restTemplate);
    }

    @Test
    void extractDetails_validResponse_mapsSeparateFieldsAndOmitsPiiInToString() {
        String json = """
                {
                  "empty_or_scanned": false,
                  "details_extracted": true,
                  "model_version": "gemini-2.5-flash",
                  "full_name": "Kasun Silva",
                  "email": "kasun@example.com",
                  "phone": "+94 77 123 4567",
                  "location": "Colombo",
                  "summary": "Java engineer",
                  "experience_years": 5,
                  "skills": ["Java", "Spring Boot"],
                  "experience": [{"title": "SWE", "company": "Acme", "start_date": "2021", "end_date": "2026", "description": "APIs"}],
                  "education": [{"degree": "BSc", "field_of_study": "CS", "institution": "UoM", "graduation_year": 2020}],
                  "certifications": ["AWS SAA"],
                  "languages": ["English"]
                }
                """;
        server.expect(requestTo("http://ai-service:8000/api/v1/extract-details"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess(json, MediaType.APPLICATION_JSON));

        ExtractedCvDetailsResult result = extractor.extractDetails(
                "%PDF-1.4".getBytes(StandardCharsets.US_ASCII), "cv.pdf", "application/pdf");

        assertThat(result).isNotNull();
        assertThat(result.detailsExtracted()).isTrue();
        assertThat(result.emptyOrScanned()).isFalse();
        assertThat(result.fields().fullName()).isEqualTo("Kasun Silva");
        assertThat(result.fields().skills()).containsExactly("Java", "Spring Boot");
        assertThat(result.fields().education()).hasSize(1);
        assertThat(result.toString()).doesNotContain("Kasun", "kasun@example.com", "+94");
        assertThat(result.fields().toString()).doesNotContain("Kasun", "kasun@example.com");
        server.verify();
    }

    @Test
    void extractDetails_emptyBytes_throwsUnreadable() {
        assertThatThrownBy(() -> extractor.extractDetails(new byte[0], "cv.pdf", "application/pdf"))
                .isInstanceOf(UnreadableCvException.class);
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 413, 415, 422})
    void extractDetails_unreadableHttpStatus_throwsUnreadable(int statusCode) {
        server.expect(requestTo("http://ai-service:8000/api/v1/extract-details"))
                .andRespond(withStatus(HttpStatus.valueOf(statusCode)));

        byte[] bytes = "%PDF-bad".getBytes(StandardCharsets.US_ASCII);
        assertThatThrownBy(() -> extractor.extractDetails(bytes, "bad.pdf", "application/pdf"))
                .isInstanceOf(UnreadableCvException.class);
        server.verify();
    }

    @Test
    void extractDetails_nullResponse_returnsNull() {
        server.expect(requestTo("http://ai-service:8000/api/v1/extract-details"))
                .andRespond(withSuccess("", MediaType.APPLICATION_JSON));

        assertThat(extractor.extractDetails(
                "%PDF-1.4".getBytes(StandardCharsets.US_ASCII), null, null)).isNull();
        server.verify();
    }
}
