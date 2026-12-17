package com.talentpipe.application.dto;

/**
 * Query parameters for {@code GET /api/v1/jobs/{jobId}/applications}.
 */
public record ApplicationListQuery(
        String sort,
        String status,
        Integer page,
        Integer size
) {

    public static final int DEFAULT_PAGE = 0;
    public static final int DEFAULT_SIZE = 20;
    public static final int MAX_SIZE = 100;
    public static final int MAX_PAGE = 10_000;

    public String sortOrDefault() {
        return (sort == null || sort.isBlank()) ? "score" : sort.trim();
    }

    public int safePage() {
        int raw = page == null ? DEFAULT_PAGE : page;
        return Math.min(Math.max(raw, 0), MAX_PAGE);
    }

    public int safeSize() {
        int raw = size == null ? DEFAULT_SIZE : size;
        return Math.min(Math.max(raw, 1), MAX_SIZE);
    }
}
