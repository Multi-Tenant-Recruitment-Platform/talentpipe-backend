package com.talentpipe.application.dto;

import com.talentpipe.application.entity.StageEventType;
import java.util.UUID;

/**
 * Who (or what) caused one application history line.
 *
 * <ul>
 *   <li>{@link #SYSTEM} — the platform itself (submission, candidate withdrawal); no actor</li>
 *   <li>{@link #AUTOMATIC} — AI screening (including a screening failure or skip)</li>
 *   <li>{@link #MANUAL} — a company member (recruiter/owner) moved or decided the application</li>
 * </ul>
 */
public enum HistoryOrigin {
    SYSTEM,
    AUTOMATIC,
    MANUAL;

    /** Screening is automatic, whoever is named; otherwise a named actor is a company member. */
    public static HistoryOrigin of(StageEventType type, UUID actorUserId) {
        return switch (type) {
            case AI_SCREENED, SCREENING_FAILED, SCREENING_SKIPPED -> AUTOMATIC;
            default -> actorUserId == null ? SYSTEM : MANUAL;
        };
    }
}
