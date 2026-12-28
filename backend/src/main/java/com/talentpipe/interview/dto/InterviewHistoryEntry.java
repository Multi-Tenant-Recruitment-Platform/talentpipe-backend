package com.talentpipe.interview.dto;

import com.talentpipe.interview.entity.InterviewAction;
import java.time.Instant;
import java.util.Map;

/** One recorded change to an interview, newest first. */
public record InterviewHistoryEntry(
        InterviewAction action,
        Instant at,
        String actorName,
        Map<String, Object> previousState,
        Map<String, Object> newState) {
}
