package com.talentpipe.ai;

import java.util.Set;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestTemplate;

/**
 * Shared multipart upload and HTTP error mapping for CV endpoints on the AI sidecar.
 */
final class AiMultipartRequests {

    private static final String DEFAULT_FILENAME = "cv.bin";
    private static final Set<Integer> UNREADABLE_STATUS_CODES = Set.of(
            HttpStatus.BAD_REQUEST.value(),
            HttpStatus.PAYLOAD_TOO_LARGE.value(),
            HttpStatus.UNSUPPORTED_MEDIA_TYPE.value(),
            HttpStatus.UNPROCESSABLE_ENTITY.value());

    private AiMultipartRequests() {
        // utility
    }

    static <T> T postCv(RestTemplate restTemplate, String path, CvUploadPayload upload, Class<T> responseType) {
        if (upload.fileBytes() == null || upload.fileBytes().length == 0) {
            throw new UnreadableCvException("CV file content must not be empty");
        }
        HttpEntity<MultiValueMap<String, Object>> entity = buildMultipartEntity(
                upload.fileBytes(), safeFilename(upload.filename()), resolveMediaType(upload.mimeType()));
        try {
            return restTemplate.postForObject(path, entity, responseType);
        } catch (HttpClientErrorException ex) {
            int statusCode = ex.getStatusCode().value();
            if (UNREADABLE_STATUS_CODES.contains(statusCode)) {
                throw new UnreadableCvException(
                        "CV file could not be extracted (HTTP " + statusCode + ")", ex);
            }
            throw ex;
        }
    }

    private static HttpEntity<MultiValueMap<String, Object>> buildMultipartEntity(
            byte[] fileBytes, String safeName, MediaType partMediaType) {
        HttpHeaders partHeaders = new HttpHeaders();
        partHeaders.setContentType(partMediaType);
        ByteArrayResource resource = new ByteArrayResource(fileBytes) {
            @Override
            public String getFilename() {
                return safeName;
            }
        };
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add("file", new HttpEntity<>(resource, partHeaders));

        HttpHeaders requestHeaders = new HttpHeaders();
        requestHeaders.setContentType(MediaType.MULTIPART_FORM_DATA);
        return new HttpEntity<>(body, requestHeaders);
    }

    private static String safeFilename(String filename) {
        return (filename == null || filename.isBlank()) ? DEFAULT_FILENAME : filename;
    }

    private static MediaType resolveMediaType(String mimeType) {
        if (mimeType == null || mimeType.isBlank()) {
            return MediaType.APPLICATION_OCTET_STREAM;
        }
        return MediaType.parseMediaType(mimeType);
    }

    record CvUploadPayload(byte[] fileBytes, String filename, String mimeType) {
        @Override
        public boolean equals(Object other) {
            return this == other
                    || (other instanceof CvUploadPayload payload
                    && java.util.Objects.equals(filename, payload.filename)
                    && java.util.Objects.equals(mimeType, payload.mimeType)
                    && java.util.Arrays.equals(fileBytes, payload.fileBytes));
        }

        @Override
        public int hashCode() {
            return 31 * java.util.Objects.hash(filename, mimeType) + java.util.Arrays.hashCode(fileBytes);
        }

        @Override
        public String toString() {
            int size = fileBytes == null ? 0 : fileBytes.length;
            return "CvUploadPayload[size=" + size + " bytes]";
        }
    }
}
